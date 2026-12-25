# API de aceptación de invitaciones

Este documento describe la aceptación de una invitación empresarial por su destinatario. Hay dos interfaces:

- **REST** en Gateway Service: `POST /invitations/{invitationId}/accept`.
- **gRPC** en Company Service: `CompanyService.AcceptInvitation`.

La creación de invitaciones está en [company-invitation-api.md](company-invitation-api.md) y el modelo en [company-invitations.md](company-invitations.md).

> **El token de invitación no sustituye la autenticación.** El destinatario debe iniciar sesión con **su propia cuenta**, con el **correo verificado** igual al de la invitación. El token es opcional (ver [Aceptar sin token](#aceptar-sin-token)); si se envía, debe ser el vigente. Abrir el enlace del correo no acepta nada: la aceptación es siempre un `POST` explícito.

## Resumen de reglas

- El rol y la empresa salen de la **invitación almacenada**; el usuario, del **JWT validado**. El cliente solo envía `invitationId` (ruta) y, si viene del enlace, `token` (cuerpo).
- No se exige membresía previa ni permisos empresariales: el destinatario normalmente todavía no pertenece a la empresa.
- La membresía se crea `ACTIVE` en la **misma transacción** que la transición `PENDING → ACCEPTED`.
- Una identidad puede pertenecer a varias empresas con roles distintos; los permisos no cruzan empresas.
- No modifica Keycloak (ni roles globales, ni grupos, ni tokens), no publica eventos Kafka, no envía correos y no depende de Kafka, Notification Service ni Mailpit.
- El entorno de desarrollo sigue usando exclusivamente correos simulados en Mailpit.

## Contrato REST

```http
POST /invitations/{invitationId}/accept
Authorization: Bearer <access_token del destinatario>
Content-Type: application/json

{
  "token": "<token de la invitación>"
}
```

| Elemento | Regla |
|---|---|
| `invitationId` (ruta) | UUID canónico de 36 caracteres. Es la única fuente del identificador. |
| `token` (cuerpo) | Opcional: con `{}` autoriza el correo verificado. Si se envía, de tipo texto, no vacío y exactamente el formato de `InvitationTokenGenerator`: 43 caracteres `[A-Za-z0-9_-]` (32 bytes en Base64 URL-safe sin relleno). **No se recorta ni se cambian mayúsculas.** |
| Cualquier otra propiedad | 400 (`<campo>: campo no permitido`). Incluye `companyId`, `userId`, `email`, `role`, `membershipStatus`, `invitationStatus`, `acceptedBy`, `acceptedAt`, `tokenHash`, `ownerId`. |
| Token en query, ruta o headers | No se lee de ahí. `?token=` se ignora (equivale a no enviar token). |
| `GET` | No existe (405). |

**Política de propiedades desconocidas:** rechazo estricto, igual que `POST /companies/{companyId}/invitations`. El cuerpo se decodifica como objeto JSON y `AcceptInvitationBody` se construye solo con `token`; no hay asignación masiva.

### Respuesta 200

Se usa 200 (no 201): es una acción sobre una invitación existente y es idempotente para el mismo destinatario.

```json
{
  "success": true,
  "message": "Invitación aceptada correctamente",
  "data": {
    "invitationId": "7b52d0d8-13dc-40a3-a227-784ce970de01",
    "membershipId": "c76aa160-a12f-40ec-a93c-b305fc93dd01",
    "companyId": 10,
    "userId": "16e6b328-d953-4ebc-a277-c301a0ac182d",
    "role": "ACCOUNTANT",
    "membershipStatus": "ACTIVE",
    "invitationStatus": "ACCEPTED",
    "acceptedAt": "2026-12-14T16:00:00.123456Z"
  }
}
```

- `userId` es el UUID interno de User Service, nunca el `sub` de Keycloak.
- `membershipStatus` es el estado **actual** de la membresía (ver [Idempotencia](#idempotencia)).
- Los enums usan los nombres simples del API REST (`ACCOUNTANT`, `ACTIVE`, `ACCEPTED`).
- `acceptedAt` es ISO-8601 UTC con la precisión de PostgreSQL (microsegundos).
- Nunca se devuelven el token, su hash, material cifrado, el enlace, el JWT, datos SMTP ni la lista de permisos.
- **Todas** las respuestas de esta operación (también los errores) llevan `Cache-Control: no-store`.

### Errores

| Escenario | gRPC | HTTP | `message` / `data` |
|---|---|---|---|
| Aceptación exitosa | `OK` | 200 | `Invitación aceptada correctamente` |
| Repetición por el mismo destinatario | `OK` | 200 | Mismo resultado, sin efectos nuevos |
| `Authorization` ausente o vacío | — (no se llama a Company Service) | 401 | `Se requiere autenticación` |
| JWT inválido o expirado | `UNAUTHENTICATED` | 401 | `Se requiere autenticación` |
| `invitationId` no es UUID; token vacío, largo o con formato inválido; campos no permitidos | — (Gateway) o `INVALID_ARGUMENT` | 400 | `Error de validación` / `campo: mensaje` (sin el valor recibido) |
| Cuerpo ausente o no es un objeto JSON | — | 400 | `body: ...` |
| `Content-Type` distinto de JSON | — | 415 | `Tipo de contenido no soportado` |
| Perfil interno inexistente (no se ejecutó `BootstrapUser`) | `NOT_FOUND` | 404 | `No se pudo procesar la solicitud` |
| Usuario inactivo o correo no verificado | `PERMISSION_DENIED` | 403 | ídem |
| Correo del JWT distinto del perfil de User Service | `PERMISSION_DENIED` | 403 | ídem |
| **Invitación inexistente, token incorrecto (si se envió) o destinatario distinto** | `PERMISSION_DENIED` (mensaje único) | 403 | ídem — no se distinguen |
| Invitación expirada | `INVALID_ARGUMENT` | 400 | `La invitación expiró` |
| Invitación revocada | `INVALID_ARGUMENT` | 400 | `La invitación fue revocada` |
| Invitación ya aceptada por otra cuenta | `ALREADY_EXISTS` | 409 | `No se pudo procesar la solicitud` |
| Ya es miembro ACTIVE de la empresa | `ALREADY_EXISTS` | 409 | ídem |
| Membresía previa SUSPENDED o INACTIVE | `PERMISSION_DENIED` | 403 | ídem |
| Conflicto concurrente (versión o unicidad) | `ALREADY_EXISTS` | 409 | ídem |
| User Service no disponible | `UNAVAILABLE` | 503 | ídem |
| Deadline excedido | `DEADLINE_EXCEEDED` | 504 | ídem |
| Error inesperado (incluida persistencia) | `INTERNAL` | 500 | ídem; sin SQL |

- No se añadió ningún `ErrorCode`. El catálogo compartido no tiene `FAILED_PRECONDITION`, y `InvitationStateException` ya clasifica las transiciones inválidas como `INVALID_ARGUMENT` (ver [company-invitations.md](company-invitations.md#ciclo-de-vida)). Por eso expirada y revocada responden **400**, no 409. Si se incorpora `FAILED_PRECONDITION`, conviene reclasificarlas.
- Los estados (expirada, revocada, ya aceptada, ya miembro) **solo** se revelan después de comprobar el token y la identidad. Antes, cualquier fallo es el mismo 403.

### Aceptar sin token

`POST /invitations/{invitationId}/accept` con cuerpo `{}`. Lo usa "Mis invitaciones" del frontend: quien se registra después de abrir el enlace suele verificar su correo en otra pestaña y pierde el token.

- Autoriza la **identidad verificada** del destinatario, con la misma regla que `POST /invitations/{id}/decline`: correo verificado del JWT, igual al del perfil y al de la invitación.
- Se aplican las mismas reglas de estado, membresía, idempotencia y auditoría. Otro destinatario o una invitación inexistente dan el mismo 403.
- **Compromiso asumido:** el enlace deja de ser un segundo factor. Quien controle una cuenta con ese correo verificado puede aceptar; ya podía leer el enlace en ese buzón.
- Un token presente pero vacío o mal formado es 400, y uno incorrecto o de un envío anterior es 403: nunca se ignoran.

## Contrato gRPC (`company.proto`)

Cambio aditivo y retrocompatible: no se modificó ningún mensaje, enum ni número de campo existente.

```protobuf
service CompanyService {
  rpc CreateCompany(CreateCompanyRequest) returns (CompanyResponse);
  rpc CreateInvitation(CreateInvitationRequest) returns (CompanyInvitationResponse);
  rpc AcceptInvitation(AcceptInvitationRequest) returns (AcceptInvitationResponse);
}

enum MembershipStatus {
  MEMBERSHIP_STATUS_UNSPECIFIED = 0;
  MEMBERSHIP_STATUS_ACTIVE = 1;
  MEMBERSHIP_STATUS_SUSPENDED = 2;
  MEMBERSHIP_STATUS_INACTIVE = 3;
}

// SENSIBLE: no registrar este mensaje ni su toString().
message AcceptInvitationRequest {
  string invitation_id = 1;
  optional string token = 2;  // ausente: autoriza la identidad verificada
}

message AcceptInvitationResponse {
  string invitation_id = 1;
  string membership_id = 2;
  int64 company_id = 3;
  string user_id = 4;
  CompanyRole role = 5;
  MembershipStatus membership_status = 6;
  InvitationStatus invitation_status = 7;
  google.protobuf.Timestamp accepted_at = 8;
}
```

- `MembershipStatus` refleja el enum de dominio (`ACTIVE`, `SUSPENDED`, `INACTIVE`); `CompanyRole` e `InvitationStatus` se reutilizan.
- `CompanyInvitationGrpcMapper` traduce con `switch` explícitos (sin ordinales). Valida la forma (UUID canónico, formato del token) sin consultar nada y sin repetir el valor recibido en los mensajes.

## Componentes y flujo

```text
Postman / futuro frontend
   │ POST /invitations/{id}/accept   Authorization: Bearer <JWT del destinatario>   {"token": "..."}
   ▼
Gateway Service ─ InvitationGatewayController
   │ 401 sin Authorization · 400 forma inválida (no llama a Company Service) · Cache-Control: no-store
   │ CompanyServiceClient.acceptInvitation   (canal compartido, deadline company.grpc.timeout,
   │                                          metadata authorization = header original, sin reintentos)
   ▼
Company Service ─ GrpcAuthenticationInterceptor  (firma JWKS, issuer, expiración)
   ▼
CompanyGrpcService.acceptInvitation
   │ CompanyInvitationGrpcMapper.toCommand          (forma; INVALID_ARGUMENT sin llamar a User Service)
   ▼
CompanyInvitationFacade.acceptInvitation            (rechaza ejecutarse dentro de una transacción; métricas)
   │ CurrentUserResolver.resolveWithTokenEmail() ──gRPC + JWT original──▶ User Service.GetCurrentUser
   │     → UUID interno, ACTIVE, correo verificado, y correo del JWT == correo del perfil
   ▼
AcceptInvitationService.acceptInvitation            @Transactional — sin llamadas remotas
   BEGIN
    1. Actor verificado · token con formato válido
    2. SELECT ... FROM company_invitations WHERE id = ? FOR UPDATE
    3. (sin token ∨ token == hash, tiempo constante) ∧ correo verificado == correo de la invitación   → si no: 403 único
    4. ACCEPTED por este usuario → repetición idempotente (sin escrituras)
       ACCEPTED por otro → 409 · REVOKED / vencida → 400
    5. Membresía previa en la empresa: ACTIVE → 409 · SUSPENDED/INACTIVE → 403 (sin cambios)
    6. markAccepted(userId, now)
    7. INSERT company_memberships (ACTIVE, rol de la invitación)  + UPDATE company_invitations   (flush)
   COMMIT
   ▼
AcceptInvitationResponse → AcceptedInvitationBody → ApiResponse (200)
```

### Secuencia

```text
Destinatario     Gateway            Company Service                    User Service   PostgreSQL
    │ POST accept   │                      │                                  │              │
    │──────────────▶│ valida forma         │                                  │              │
    │               │── AcceptInvitation ─▶│ valida JWT (JWKS)                │              │
    │               │   (JWT original)     │── GetCurrentUser (mismo JWT) ───▶│              │
    │               │                      │◀── UUID, correo, ACTIVE ─────────│              │
    │               │                      │ correo JWT == perfil             │              │
    │               │                      │── BEGIN; SELECT … FOR UPDATE ──────────────────▶│
    │               │                      │   token/hash, correo, estado     │              │
    │               │                      │── INSERT membership; UPDATE invitation; COMMIT ▶│
    │               │◀── OK (tras commit) ─│                                  │              │
    │◀── 200 ───────│                      │                                  │              │
```

## Autenticación y resolución de identidad

- **Gateway Service no valida el JWT**: solo exige que `Authorization` esté presente y lo reenvía sin cambios como metadata gRPC. No genera ni sustituye tokens, y no acepta headers como `X-User-Id` o `X-Company-Id` (los ignora).
- **Company Service** valida firma (JWKS), issuer y expiración con `GrpcAuthenticationInterceptor`. La audiencia sigue la política existente (no se valida en esta etapa).
- `CurrentUserResolver` propaga el mismo JWT a `GetCurrentUser`. User Service lo vuelve a validar, exige `email_verified` y devuelve el UUID interno y el estado. **No hay Lazy Provisioning**: si el perfil no existe, 404; el usuario debe ejecutar antes `POST /users/me/bootstrap`.
- La llamada a User Service ocurre **antes** de abrir la transacción; nunca con la invitación bloqueada.

### Consistencia del correo verificado

La autorización depende del correo, así que la aceptación usa `CurrentUserResolver.resolveWithTokenEmail()`:

- Exige que el JWT validado tenga `email` y `email_verified = true`.
- Exige que ese correo, normalizado (`EmailNormalizer.canonical`), sea igual al correo de la proyección de User Service.
- Si no coinciden, 403. No se confía en una proyección desactualizada ni se actualiza User Service desde Company Service.

`CreateCompany` y `CreateInvitation` siguen usando `resolve()` sin esta comprobación (su comportamiento no cambia).

**Limitación:** User Service no sincroniza el correo después del aprovisionamiento. Si un usuario cambia su correo en Keycloak, la aceptación fallará con 403 hasta que exista una política de sincronización. A la inversa, un JWT emitido antes de un cambio de correo sigue siendo válido hasta expirar (5 minutos en el realm local).

## Autorización

- Se fundamenta en: JWT válido, usuario ACTIVE, correo verificado igual al del destinatario, token correcto si se envía e invitación vigente.
- **No** se usa `requireActiveMembership`, `MEMBERS_INVITE` ni `COMPANY_READ` como precondición.
- Después del commit, `CompanyAuthorizationService` ve la nueva membresía y aplica los permisos del rol real (por ejemplo, ACCOUNTANT obtiene `COMPANY_READ` y `FINANCE_MANAGE`, pero no `MEMBERS_INVITE`). El RBAC empresarial sigue dependiendo solo de Company DB: no se añaden roles al access token ni se emite un JWT nuevo.
- Una invitación no puede cambiar el rol de una membresía existente ni reactivar una membresía suspendida o inactiva.

## Protección del token

| Punto | Medida |
|---|---|
| Transporte | Solo en el cuerpo de un `POST`. Nunca en la URL, query, headers ni cookies. |
| Gateway | `AcceptInvitationBody` no es record ni `Serializable`; `toString()` → `token=REDACTED`. Los errores de validación usan mensajes fijos sin el valor. El controlador solo registra estado y duración. No hay wiretap ni registro de solicitudes configurado. |
| Cliente gRPC | No registra la solicitud ni `Authorization`. |
| Company Service | No se registra `AcceptInvitationRequest` (su `toString()` generado incluiría el token); no se modificaron clases generadas. `AcceptCompanyInvitationCommand` oculta el token en `toString()`. Los logs llevan solo `invitationId`, `companyId`, `membershipId`, código y duración. |
| Comparación | SHA-256 del token presentado contra `token_hash` en tiempo constante. El token presentado no se persiste. |
| Métricas | Sin token, correo ni identificadores como etiquetas. |
| Respuesta | Sin token, hash, cifrado ni enlace; `Cache-Control: no-store`. |

No se usa el token como correlation ID, cache key ni etiqueta.

## Atomicidad y concurrencia

- `INSERT company_memberships` y `UPDATE company_invitations SET status = 'ACCEPTED'` se ejecutan en la misma transacción. Si cualquiera falla, se revierten ambos (probado con un trigger que rechaza el UPDATE de la invitación).
- `SELECT ... FOR UPDATE` serializa aceptaciones concurrentes de la misma invitación: la segunda espera, ve `ACCEPTED` y responde como repetición idempotente. Probado con 8 solicitudes simultáneas: una sola membresía y un solo `acceptedAt`.
- `uk_company_memberships_company_user` es la garantía final contra membresías duplicadas (violación → 409). `@Version` cubre los conflictos con futuras operaciones sobre la invitación (→ 409).
- No hay sincronización local, Redis, transacciones distribuidas ni llamadas remotas dentro de la transacción.

## Idempotencia

Política: **repetir la aceptación con el mismo destinatario y el mismo token devuelve 200 sin efectos nuevos.**

- Misma `membershipId`, mismo `acceptedAt`, mismo `acceptedBy`; no se escribe nada (ni `updated_at`).
- `membershipStatus` es el estado **actual**: si la membresía fue suspendida después, se responde `SUSPENDED` y no se reactiva.
- Si la invitación la aceptó otra cuenta, o la membresía ya no existe, 409.
- El Gateway y el cliente gRPC no reintentan. Un timeout o desconexión **no garantiza** que la transacción se haya revertido; el usuario puede repetir la solicitud con seguridad.

## Observabilidad

| Métrica | Etiquetas |
|---|---|
| `sanigest.company.invitation.accept.success` | `replayed` (`true`/`false`) |
| `sanigest.company.invitation.accept.failure` | `code` (`ErrorCode`) |
| `sanigest.company.invitation.accept.conflict` | — |
| `sanigest.company.invitation.accept.duration` | `outcome` (`success`/`failure`) |

## Enlace de invitación y frontend

El correo contiene `http://localhost:3000/invitations/accept#invitationId=<UUID>&token=<TOKEN>` (formato de `InvitationLinkBuilder`, sin cambios). Los valores van en el **fragmento**, que el navegador no envía al servidor. El frontend (`features/invitations`):

1. Lee `invitationId` y `token` del fragmento y lo elimina de la barra de direcciones (`history.replaceState`).
2. Antes de ir a Keycloak muestra "Te invitaron a una empresa", con *Crear cuenta* e *Iniciar sesión*. No consulta si el correo ya tiene cuenta: lo revelaría.
3. Ejecuta `POST /users/me/bootstrap` tras el login.
4. En la misma pestaña, va a la página de aceptación con el token. En otra (p. ej. la del correo de verificación), la bienvenida lista las invitaciones pendientes y se aceptan sin token.
5. Aceptar siempre es una acción explícita, con casilla de consentimiento.
6. Envía el token solo en el cuerpo del `POST`.
7. Mantiene el token solo en memoria (o `sessionStorage` acotado a la pestaña durante el login), nunca en almacenamiento persistente, en el parámetro OAuth `state` ni en URLs de redirección de Keycloak.

## Prueba completa con Postman, Keycloak y Mailpit

Usuarios ficticios: `owner@example.com`, `accountant@example.com`, `another-user@example.com`. No use direcciones reales. Detalle de la colección en [postman.md](postman.md).

**A. Propietario.** Registre `owner@example.com` en Keycloak, verifique el correo en Mailpit (`http://localhost:8025`), obtenga el token de la colección, ejecute *Inicializar perfil* y *Crear empresa → 201*.

**B. Invitación.** Ejecute *Aceptación · propietario → Crear invitación para el destinatario → 201* (`recipient_email = accountant@example.com`). La entrega es asíncrona: espere a que el correo aparezca en Mailpit. Estados esperados:

```sql
-- company-db
SELECT status FROM company_invitations WHERE id = '<invitation_id>';          -- PENDING
SELECT status FROM outbox_events WHERE aggregate_id = '<invitation_id>';      -- PUBLISHED
-- notification-db: inbox PROCESSED y notificación SENT (ver notification-delivery-worker.md)
```

**C. Recuperar el token.** En Mailpit abra el mensaje para `accountant@example.com` y copie del enlace el `invitationId` y el `token`. Ponga el token **solo en el valor actual** de `invitation_token` en Postman. No lo pegue en evidencias, tickets ni documentación.

**D. Identidad incorrecta.** Ejecute *Aceptar con la cuenta del propietario → 403*: token correcto, cuenta equivocada. No se crea membresía y la respuesta no revela destinatario, empresa ni rol. Para `another-user@example.com`, use el token de la carpeta del destinatario iniciando sesión con esa cuenta: también 403.

**E. Destinatario.** En la carpeta *Aceptación · destinatario* pulse **Get New Access Token** (fuerza `prompt=login`) e inicie sesión o regístrese como `accountant@example.com`; verifique el correo en Mailpit. Ejecute *Inicializar perfil del destinatario → 200*.

**F. Aceptar.** *Aceptar invitación → 200* y *Repetir aceptación → 200 (idempotente)*. Verifique:

```sql
SELECT status, accepted_by, accepted_at FROM company_invitations WHERE id = '<invitation_id>';   -- ACCEPTED
SELECT role, status FROM company_memberships WHERE company_id = <company_id>;                   -- OWNER/ACTIVE y ACCOUNTANT/ACTIVE
SELECT count(*) FROM outbox_events WHERE aggregate_id = '<invitation_id>';                      -- 1 (no hay evento nuevo)
```

```bash
docker compose exec company-db psql -U <usuario> -d <base> -c "<consulta>"
```

**G. Independencia.** Compruebe que no hay identidades ni perfiles duplicados (consulta de [postman.md](postman.md)), que la membresía OWNER no cambió, que Mailpit no recibió correos nuevos durante la aceptación y que los roles del realm del destinatario en Keycloak no cambiaron.

**Usuario existente en otra empresa.** Repita B–F invitando a `owner@example.com` desde una segunda empresa de otro propietario: el mismo UUID interno queda como OWNER en A y ACCOUNTANT en B, sin usuarios duplicados.

## Resiliencia

| Escenario | Resultado esperado | Cómo se verificó |
|---|---|---|
| Kafka detenido | La aceptación funciona: no usa Kafka | Prueba de integración sin Kafka; el servicio no tiene dependencias de outbox ni Kafka (comprobado por reflexión) |
| Notification Service o Mailpit detenidos | Funciona con un token ya obtenido | Ídem; no hay llamadas a esos servicios |
| User Service no disponible | 503 / 504; invitación PENDING, sin membresía | Prueba de integración (`UNAVAILABLE`, `DEADLINE_EXCEEDED`) |
| Respuesta perdida tras el commit | Repetir devuelve 200 con la misma membresía | Prueba de integración TC-07 |

Para probar manualmente con contenedores: `docker compose stop kafka notification-service mailpit`, aceptar una invitación cuyo token ya tenga y `docker compose start ...` al terminar. Hágalo solo en su entorno local.

## Pruebas automatizadas

| Clase | Cubre |
|---|---|
| `CompanyInvitationGrpcMapperAcceptTest` | UUID, token exacto, formatos inválidos sin eco, enums, timestamps, ausencia de secretos |
| `CompanyGrpcServiceAcceptInvitationTest` | Flujo, resolución de identidad, mapeo de errores, una sola terminación, métricas |
| `CurrentUserResolverTokenEmailTest` | Correo del JWT frente al perfil |
| `AcceptInvitationServiceTest` | Ramas sin base de datos (aceptada por otro, conflictos) |
| `AcceptInvitationGrpcIntegrationTest` (PostgreSQL real) | TC-01 a TC-10, multiempresa, destinatario incorrecto, User Service caído, RBAC posterior |
| `CompanyServiceClientAcceptInvitationTest` | Metadata, token intacto, deadline, canal, cancelación, sin reintentos |
| `InvitationGatewayControllerTest` | 200, validación, 401, mapeo de errores, `no-store`, sin secretos, no bloqueo, cancelación |

## Requisitos pendientes antes de producción

- **HTTPS/TLS** de extremo a extremo (cliente → Gateway y Gateway → Company Service). El HTTP local y el canal gRPC sin TLS son solo de desarrollo.
- Validación de audiencia del JWT y, si se decide, validación del JWT en el Gateway.
- Límites de frecuencia en `POST /invitations/{id}/accept` contra intentos de adivinar tokens (aunque 256 bits de entropía lo hacen inviable, limita el abuso).
- Política de sincronización del correo entre Keycloak y User Service.
- Código `FAILED_PRECONDITION` en el catálogo compartido para reclasificar expirada/revocada como 409.
