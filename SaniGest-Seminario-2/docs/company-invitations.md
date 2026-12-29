# Invitaciones empresariales

Este documento describe el modelo `CompanyInvitation` de Company Service y el caso de uso interno que crea invitaciones. Al crearse, cada invitación registra de forma atómica el evento `company.invitation.created.v1` en el Transactional Outbox (ver [company-outbox.md](company-outbox.md)). El Outbox Publisher lo publica en Kafka ([company-outbox-publisher.md](company-outbox-publisher.md)). La aceptación está en [company-invitation-accept-api.md](company-invitation-accept-api.md). Siguen pendientes la revocación y el reenvío.

> **Las invitaciones creadas todavía no se envían por correo.** El evento se publica en Kafka con el token cifrado (AES-256-GCM), pero Notification Service todavía no lo consume: por ahora solo existe su infraestructura ([notification-service.md](notification-service.md)). Ni `PENDING` ni `PUBLISHED` significan que el correo se haya enviado. No hay que habilitar el flujo para usuarios reales hasta que la entrega esté completa.

Company Service es la única fuente de verdad de las invitaciones. Ni User Service, ni Keycloak, ni Gateway, ni el futuro Notification Service las almacenan.

## Modelo

| Columna | Tipo | Notas |
|---|---|---|
| `id` | uuid, PK | Generado. Independiente del token. |
| `company_id` | bigint, FK → `companies` | `fk_company_invitations_company`, sin cascada |
| `email` | varchar(254) | Normalizado (ver más abajo) |
| `role` | varchar(30) | `CompanyRole`, nunca `OWNER` |
| `token_hash` | varchar(64), único | SHA-256 hexadecimal en minúsculas |
| `status` | varchar(20) | `PENDING`, `ACCEPTED`, `EXPIRED`, `REVOKED` |
| `invited_by` | uuid | UUID interno de User Service |
| `accepted_by`, `revoked_by` | uuid, nulos | UUID internos de User Service |
| `expires_at` | timestamptz | Obligatorio, posterior a `created_at` |
| `accepted_at`, `revoked_at` | timestamptz, nulos | |
| `created_at`, `updated_at` | timestamptz | `created_at` no se modifica |
| `version` | bigint | Bloqueo optimista (`@Version`) |

No existe ninguna columna para el token original.

```text
companies (Company DB)
   │ 1
   ├──────────────< company_memberships   (user_id ··> User Service)
   │ 1
   └──────────────< company_invitations   (invited_by / accepted_by / revoked_by ··> User Service)

──<  foreign key física (misma base de datos)
··>  referencia lógica por UUID interno: sin relación JPA ni foreign key entre bases de datos
```

Una invitación **no es una membresía**. Crearla o guardarla no crea usuarios en Keycloak, ni perfiles en User Service, ni filas en `company_memberships`. La membresía se crea solo cuando `AcceptInvitationService` valida la invitación (ver [company-invitation-accept-api.md](company-invitation-accept-api.md)). El destinatario no tiene que existir todavía en SaniGest.

## Ciclo de vida

```text
                 markAccepted(userId, now)    [PENDING y now < expiresAt]
          ┌─────────────────────────────────▶ ACCEPTED
          │
  ──▶ PENDING ── markRevoked(userId, now) ──▶ REVOKED     [PENDING y now < expiresAt]
          │
          └── markExpired(now) ─────────────▶ EXPIRED     [PENDING y now ≥ expiresAt]

  ACCEPTED, REVOKED y EXPIRED son terminales.
```

Las transiciones inválidas lanzan `InvitationStateException` (un `ServiceException` con código `INVALID_ARGUMENT` y un `Reason`):

| Intento | Reason |
|---|---|
| Aceptar o revocar una invitación ya ACCEPTED | `ALREADY_ACCEPTED` |
| Cualquier transición desde REVOKED | `REVOKED` |
| Cualquier transición desde EXPIRED | `EXPIRED` |
| Aceptar o revocar una PENDING ya vencida | `EXPIRED` (el estado no cambia) |
| Marcar como EXPIRED antes de `expiresAt` | `NOT_EXPIRED` |

Ninguna invitación vuelve a PENDING. Para invitar de nuevo se crea otra invitación.

`InvitationStateException.Reason` permite que los casos de uso distingan el motivo sin analizar el mensaje. El catálogo compartido todavía no tiene un código de precondición fallida. Si en el futuro se agrega (equivalente a `FAILED_PRECONDITION`), conviene reclasificar estas excepciones con ese código.

Las transiciones no validan el token, no consultan servicios y **no son una autorización**.

### Expiración

- La vigencia se configura con `company.invitation.ttl` (`COMPANY_INVITATION_TTL`, por defecto `48h`). `InvitationProperties` acepta valores entre 1 minuto y 7 días. El mínimo detecta valores sin unidad: Spring interpreta `48` como 48 ms.
- Una invitación está vencida cuando `now ≥ expiresAt`, sea cual sea su estado persistido. Una invitación PENDING vencida no es aceptable. No hay ninguna tarea programada que dependa de esto.
- Las fechas llegan desde fuera de la entidad (desde un `Clock`, cuando exista el servicio) y se truncan a microsegundos, que es la precisión de PostgreSQL.

### Estado de la invitación frente a entrega del correo

`InvitationStatus` describe solo el negocio. Los estados de entrega (enviado, entregado, fallido) pertenecerán a Notification Service.

## Correo electrónico

`EmailNormalizer` aplica la política de identidad de SaniGest: **los correos se comparan sin distinguir mayúsculas**.

- Se recortan los espacios exteriores y se pasa a minúsculas con `Locale.ROOT`. Esto es coherente con Keycloak, que guarda el correo en minúsculas, y por tanto con el correo que recibe User Service.
- No se eliminan puntos ni sufijos `+`, y no se aplican reglas propias de ningún proveedor.
- Longitud máxima: 254 caracteres. El formato se valida con la anotación compartida `@ValidEmail`.

Los métodos del repositorio que reciben un correo esperan que ya esté normalizado.

## Tokens

`InvitationTokenGenerator`:

- **Token:** 32 bytes de `SecureRandom` (256 bits de entropía) en Base64 URL-safe sin relleno, es decir, 43 caracteres aptos para un enlace. No deriva de fechas, correos ni identificadores.
- **Hash:** SHA-256 en hexadecimal en minúsculas (64 caracteres). Con esa entropía no hace falta un algoritmo de hashing de contraseñas.
- `matches(raw, expectedHash)` compara en tiempo constante con `MessageDigest.isEqual`. Un token mal formado nunca coincide. `hash()` rechaza el formato inválido con `INVALID_ARGUMENT`.
- **Exposición del token:** `GeneratedInvitationToken` contiene el token y su hash, pero no es un record ni `Serializable`, no tiene getters de JavaBean y su `toString()` oculta ambos valores. Además, ningún mensaje de error ni `CompanyInvitation.toString()` incluye el token, el hash o el correo.
- **Almacenamiento:** solo se persiste el hash, y las búsquedas se hacen por `token_hash`. El token no puede reconstruirse a partir del hash.

### Entrega del token a Notification Service

El enlace de invitación necesita el token original, y la base de datos solo guarda su hash. Por eso el token viaja **cifrado con AES-256-GCM** en el payload del evento outbox. La AAD vincula el cifrado al evento, la invitación, el correo, el rol y la expiración, y el cifrado lleva el `keyId` de la clave usada. Los detalles están en [company-outbox.md](company-outbox.md).

Sigue prohibido:

- Guardar el token en texto plano en cualquier tabla o evento.
- Registrarlo en logs.

## Restricciones e índices de PostgreSQL

| Nombre | Definición | Origen |
|---|---|---|
| `company_invitations_pkey` | `PRIMARY KEY (id)` | JPA |
| `fk_company_invitations_company` | `FOREIGN KEY (company_id) REFERENCES companies(id)` | JPA |
| `uk_company_invitations_token_hash` | `UNIQUE (token_hash)` | JPA |
| `uk_company_invitations_pending_email` | `UNIQUE (company_id, email) WHERE status = 'PENDING'` | SQL |
| `ck_company_invitations_role_not_owner` | `role <> 'OWNER'` | SQL |
| `ck_company_invitations_expiration` | `expires_at > created_at` | SQL |
| `ck_company_invitations_token_hash_format` | `token_hash ~ '^[0-9a-f]{64}$'` | SQL |
| `ck_company_invitations_accepted_fields` | `accepted_by` y `accepted_at` presentes si y solo si el estado es ACCEPTED | SQL |
| `ck_company_invitations_revoked_fields` | `revoked_by` y `revoked_at` presentes si y solo si el estado es REVOKED | SQL |
| `company_invitations_role_check`, `company_invitations_status_check` | Valores válidos de los enums | Hibernate |
| `idx_company_invitations_company_status_created` | `(company_id, status, created_at)`: listados por empresa y estado; también cubre la FK | JPA |
| `idx_company_invitations_status_expires` | `(status, expires_at)`: lotes de pendientes vencidas | JPA |

### Gestión del esquema

Company Service usa Hibernate `ddl-auto: update`, sin Flyway. Hibernate no puede expresar índices parciales, y solo crea las restricciones CHECK al crear una tabla. Por eso:

- `src/main/resources/db/company-invitations.sql` contiene el índice parcial y las restricciones CHECK.
- Spring lo ejecuta en cada arranque **después** de la DDL de Hibernate, gracias a `spring.jpa.defer-datasource-initialization` y `spring.sql.init.mode: always`. Esto está configurado en `config-data/company-service.yml` y en la configuración de pruebas.
- El script es idempotente. El índice usa `CREATE ... IF NOT EXISTS`, y cada CHECK se elimina y se recrea en un único `ALTER TABLE`, que es atómico.
- Si una fila existente viola una restricción, el arranque falla en lugar de continuar sin ella.
- Para cambiar la definición del índice parcial hay que darle un nombre nuevo.
- Cuando el proyecto adopte un sistema de migraciones (por ejemplo Flyway), este script debe convertirse en su primera migración. No hay que tener los dos mecanismos a la vez.

### Invitaciones pendientes duplicadas

- La unicidad la garantiza el índice parcial, no `existsBy...`: una comprobación previa en Java no evita la carrera entre dos transacciones. Está probado con dos transacciones concurrentes reales: solo una puede completarse.
- El historial (ACCEPTED, EXPIRED, REVOKED) no bloquea nuevas invitaciones.
- El índice depende del estado persistido, no de la hora actual, porque `NOW()` no puede usarse en un índice parcial. Por eso, antes de crear una invitación nueva, `CompanyInvitationService` marca como EXPIRED la invitación PENDING vencida del mismo correo, en la misma transacción (ver [Caso de uso: crear una invitación](#caso-de-uso-crear-una-invitación)).

## Concurrencia

`@Version` detecta las modificaciones concurrentes de una misma invitación: por ejemplo, aceptar y revocar a la vez. La segunda escritura falla con `ObjectOptimisticLockingFailureException`.

`@Version` no resuelve todas las carreras. Los casos de uso deberán además:

- Ejecutar la lectura, las comprobaciones y la escritura en una sola transacción.
- Apoyarse en las restricciones de PostgreSQL.
- En la aceptación, crear la membresía en la misma transacción que la transición de estado. La restricción `uk_company_memberships_company_user` protege contra membresías duplicadas.

## Caso de uso: crear una invitación

### Componentes

| Clase | Función |
|---|---|
| `CompanyInvitationFacade` | Punto de entrada. Resuelve la identidad con `CurrentUserResolver` (gRPC) **sin** transacción abierta y delega en el servicio. Si se invoca dentro de una transacción, lo rechaza. |
| `CompanyInvitationService` | Caso de uso transaccional. Recibe `CreateCompanyInvitationCommand` y la identidad ya resuelta (`CurrentUserIdentity`). |
| `CompanyRoleDelegationPolicy` | Define qué roles puede asignar cada rol. |
| `CreateCompanyInvitationCommand` | `companyId`, `email` y `role`. No incluye invitador, token, estado ni fechas: esos los fija el servicio. |
| `CreatedCompanyInvitation` | Resultado interno: solo metadatos, sin token. |

La fachada se expone mediante `CompanyService.CreateInvitation` (gRPC) y `POST /companies/{companyId}/invitations` (Gateway). Ver [company-invitation-api.md](company-invitation-api.md).

### Secuencia

```text
Operación autenticada
  │
  ├─ CompanyInvitationFacade.createInvitation(command)         (sin transacción)
  │    └─ CurrentUserResolver.resolve() ──gRPC──▶ User Service
  │         UNAUTHENTICATED / PERMISSION_DENIED / UNAVAILABLE / DEADLINE_EXCEEDED se propagan
  │         sin tocar PostgreSQL
  │
  └─ CompanyInvitationService.createInvitation(command, identity)
       BEGIN
        1. Actor presente y con correo verificado
        2. Solicitud: companyId > 0, correo normalizado y válido, rol presente y distinto de OWNER
        3. requirePermission(companyId, actorId, MEMBERS_INVITE)
             → una consulta: membresía ACTIVE en ESTA empresa; devuelve el rol
        4. delegationPolicy.requireDelegableRole(rolActor, rolSolicitado)
        5. Correo de destino = correo verificado del actor  →  autoinvitación rechazada
        6. Cargar la empresa
        7. Buscar una invitación PENDING (empresa, correo):
             vigente  → ALREADY_EXISTS (no se modifica, no se genera token)
             vencida  → markExpired + UPDATE con flush
        8. InvitationTokenGenerator.generate()
        9. INSERT de la nueva invitación (solo el hash) con flush
       COMMIT
```

Hasta superar el paso 3 no se consulta nada de las invitaciones, así que no se revela si una empresa o sus invitaciones existen. El token solo se genera cuando todas las validaciones pasaron.

### Política de delegación

Tener un permiso no es lo mismo que poder delegar un rol. `MEMBERS_INVITE` dice que el actor puede invitar, pero no **con qué rol**. Eso lo decide `CompanyRoleDelegationPolicy`:

| Rol del actor | Roles que puede asignar |
|---|---|
| OWNER | ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER |
| ADMIN | BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER |
| BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER | Ninguno |

- OWNER no lo asigna nadie, y pedirlo da `INVALID_ARGUMENT`.
- Solo OWNER asigna ADMIN.
- Un rol nulo o sin entrada en la tabla no delega nada. No se usa `ordinal()` como jerarquía.

La política podrá reutilizarse en el futuro cambio de rol, pero no reemplaza las reglas propias de ese caso de uso (autoelevación, último OWNER, etc.).

### Errores

| Situación | Código |
|---|---|
| Sin identidad | `UNAUTHENTICATED` |
| Perfil inactivo o correo no verificado (resolver o servicio) | `PERMISSION_DENIED` |
| Sin membresía, membresía no activa o sin `MEMBERS_INVITE` | `PERMISSION_DENIED`, con el mismo mensaje genérico |
| Rol no delegable para el actor | `PERMISSION_DENIED` |
| Rol OWNER, correo inválido, `companyId` inválido o autoinvitación | `INVALID_ARGUMENT` |
| Ya existe una invitación pendiente vigente, o hay una creación concurrente | `ALREADY_EXISTS` |
| Otra operación modificó a la vez la invitación vencida | `ALREADY_EXISTS` ("intente nuevamente") |
| La empresa no existe para un actor autorizado | `NOT_FOUND` |
| User Service caído o deadline excedido | `UNAVAILABLE` / `DEADLINE_EXCEEDED` |
| Cualquier otro error de persistencia | Se propaga y se mapea a `INTERNAL` |

Solo la violación de `uk_company_invitations_pending_email` se traduce a `ALREADY_EXISTS`: el nombre de la restricción se lee de la excepción de Hibernate. Cualquier otra violación de integridad se propaga tal cual. Los mensajes públicos no incluyen nombres de restricciones, SQL, tokens ni hashes.

### Límites transaccionales

- **Antes de la transacción:** la resolución de identidad (gRPC). No se mantiene ninguna transacción de PostgreSQL abierta durante llamadas remotas, y no hay transacciones distribuidas.
- **Dentro de una única transacción local:** autorización, comprobación de duplicados, expiración de la invitación anterior e inserción de la nueva. Si falla la inserción, también se revierte la expiración (probado con un trigger que rechaza el INSERT).
- **Orden de las escrituras:** al hacer flush, Hibernate ejecuta los INSERT antes que los UPDATE. Por eso la expiración se escribe con un flush explícito antes de insertar; si no, el INSERT chocaría con el índice parcial.
- **Tras una violación de restricción:** la transacción queda marcada para rollback y no se vuelve a usar. Solo se traduce el error y se propaga.

### Concurrencia

| Carrera | Qué la resuelve | Resultado para la segunda solicitud |
|---|---|---|
| Dos creaciones simultáneas sin invitación previa | Índice único parcial: el segundo INSERT espera al primero y falla | `ALREADY_EXISTS` |
| Dos creaciones que intentan expirar la misma invitación vencida | `@Version`: el segundo UPDATE espera al primero, encuentra otra versión y no actualiza nada | `ALREADY_EXISTS` |

En ambos casos queda una sola invitación PENDING y se conserva el historial. Las dos carreras están probadas con transacciones reales: la primera se mantiene abierta hasta comprobar en `pg_locks` que la segunda está bloqueada.

**Suspensión concurrente del invitador.** Bajo READ COMMITTED, una invitación puede crearse con una membresía que otra transacción está suspendiendo en ese momento: la lectura ocurrió antes de que se confirmara la suspensión. El efecto es acotado, porque la invitación no concede acceso hasta ser aceptada y puede revocarse. Si se necesitara una serialización estricta, el protocolo sería:

- La creación lee la membresía del actor con `SELECT ... FOR SHARE` (`PESSIMISTIC_READ`).
- Toda modificación de membresías (suspender, cambiar rol, eliminar) la bloquea con `FOR UPDATE`.

Ambas operaciones deben respetar el protocolo para que funcione. Hoy no existe ninguna operación de suspensión, así que no se implementó.

### Destinatarios que ya son miembros: limitación actual

Las membresías guardan UUID internos y la invitación guarda un correo. Hoy no existe una forma autorizada de resolver un correo a un UUID. No se consulta User DB, no se copian correos en las membresías, no se usa la administración de Keycloak y no se añadió ningún RPC.

**Por tanto, al crear una invitación no se detecta si el destinatario ya es miembro.** La comprobación queda para la aceptación, que deberá respetar `uk_company_memberships_company_user` y no podrá cambiar de forma implícita el rol de una membresía existente. También podría resolverse con una futura integración de identidad autorizada.

### Invitación frente a membresía

Crear una invitación no da acceso a la empresa. No se crean membresías, usuarios de Keycloak ni perfiles de User Service, y no se publican eventos. El destinatario puede no tener cuenta todavía.

En la aceptación (`AcceptInvitationService`), el destinatario debe:

- Estar autenticado.
- Tener un **correo verificado** que coincida, ya normalizado, con el de la invitación.
- Si presenta un token (enlace del correo), que coincida mediante `matches()`. Sin token basta el correo verificado ([detalle](company-invitation-accept-api.md#aceptar-sin-token)).

La membresía se crea en la misma transacción que la transición a ACCEPTED. Revocar exigirá `INVITATIONS_REVOKE` y listar exigirá `INVITATIONS_READ`. Los métodos del repositorio no autorizan nada.

### Resultado interno y Transactional Outbox

`CreatedCompanyInvitation` es un record que solo contiene metadatos y **no incluye el token** (ni en claro, ni hash, ni cifrado):

- No es un contrato REST ni Protobuf.
- `toString()` no muestra el correo.
- El servicio solo registra en el log el id de la invitación, el id de la empresa, el rol y el `eventId`.

`createInvitation` guarda `CompanyInvitation` y `OutboxEvent` **en la misma transacción**, antes del commit:

- `OutboxEventService.append` usa `Propagation.MANDATORY`.
- Si el cifrado, la serialización o el `INSERT` del evento fallan, la invitación se revierte.

### Abuso

El endpoint `POST /companies/{companyId}/invitations` todavía no tiene límites de frecuencia ni cuotas (por actor y por empresa) para evitar el envío masivo de invitaciones. Deben implementarse antes de enviar correos reales (ver [company-invitation-api.md](company-invitation-api.md)).

## Riesgos y limitaciones

- El token se protege en el outbox y en Kafka, pero faltan Notification Service y la distribución de la clave de descifrado.
- El script de restricciones se ejecuta en cada arranque. Con tablas grandes o varias réplicas arrancando a la vez, el `ALTER TABLE` toma un bloqueo exclusivo breve y vuelve a validar las filas. Un sistema de migraciones lo eliminaría.
- La base de datos no verifica que el correo esté en minúsculas: `lower()` de PostgreSQL depende de la collation y podría no coincidir con `Locale.ROOT` en caracteres no ASCII. La normalización la garantiza la entidad. Si alguien escribe SQL directo saltándose la entidad, podría crear duplicados que solo difieran en mayúsculas.
- Las invitaciones pendientes vencidas solo se marcan como EXPIRED cuando se crea una nueva para el mismo correo. No hay tarea programada; la expiración efectiva no depende de ella.
- No se detecta, al crear la invitación, si el destinatario ya es miembro (ver la limitación descrita arriba).
- Las invitaciones creadas llegan a Kafka, pero todavía no existe el consumidor que envía el correo.
- Una suspensión concurrente del invitador puede no impedir una invitación creada al mismo tiempo (ver Concurrencia).
