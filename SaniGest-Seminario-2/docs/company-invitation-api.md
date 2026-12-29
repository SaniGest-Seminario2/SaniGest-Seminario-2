# API de creación de invitaciones

Este documento describe cómo se expone el caso de uso existente de creación de invitaciones (ver [company-invitations.md](company-invitations.md)). Hay dos interfaces:

- **REST** en Gateway Service: `POST /companies/{companyId}/invitations`.
- **gRPC** en Company Service: `CompanyService.CreateInvitation`.

No se añadió lógica de negocio nueva. La autorización, la política de delegación, la prevención de duplicados y el Transactional Outbox siguen en `CompanyInvitationService`.

> **HTTP 201 significa que la invitación quedó registrada, no que el correo se haya enviado.** La invitación y su evento se confirman juntos en PostgreSQL. El correo se entrega después, de forma asíncrona, en este orden: Outbox Publisher → Kafka → Notification Service → SMTP. En desarrollo, el destino SMTP es siempre Mailpit.

El destinatario no obtiene acceso a la empresa hasta aceptar válidamente la invitación con su propia cuenta: ver [company-invitation-accept-api.md](company-invitation-accept-api.md) (`POST /invitations/{invitationId}/accept`).

## Contrato REST

```http
POST /companies/{companyId}/invitations
Authorization: Bearer <access_token>
Content-Type: application/json

{
  "email": "accountant@example.com",
  "role": "ACCOUNTANT"
}
```

| Elemento | Regla |
|---|---|
| `companyId` (ruta) | Entero positivo de 64 bits. Es la única fuente del identificador de empresa. |
| `email` | Obligatorio, de tipo texto, con un máximo de 254 caracteres y validado con `@ValidEmail` (la misma regla del resto del sistema). Company Service lo normaliza (recorta espacios y lo pasa a minúsculas). |
| `role` | Obligatorio y de tipo texto. Uno de `OWNER`, `ADMIN`, `BILLER`, `CASHIER`, `SELLER`, `PURCHASING_MANAGER`, `ACCOUNTANT`, `VIEWER`. `OWNER` se reenvía y lo rechaza Company Service con 400. |
| Cualquier otra propiedad | Se rechaza con 400 (`<campo>: campo no permitido`). Incluye `companyId`, `invitedBy`, `status`, `token`, `tokenHash`, `expiresAt`, etc. |

**Política de propiedades desconocidas.** El Gateway mantiene la configuración global de Jackson, que ignora propiedades desconocidas, y por eso `POST /companies` no cambia. En este endpoint el cuerpo se decodifica como un objeto JSON y el DTO `CreateInvitationBody` se construye **solo** con `email` y `role`. Cualquier otra clave se rechaza explícitamente, así que no puede haber asignación masiva aunque cambie la configuración de Jackson.

### Respuesta 201

Se usa el `ApiResponse` compartido (`success`, `message`, `data`). No se añade cabecera `Location`, porque todavía no existe un endpoint de consulta.

```json
{
  "success": true,
  "message": "Invitación registrada correctamente",
  "data": {
    "id": "7b52d0d8-13dc-40a3-a227-784ce970de01",
    "companyId": 10,
    "email": "accountant@example.com",
    "role": "ACCOUNTANT",
    "status": "PENDING",
    "invitedBy": "e4d929ba-cc79-41ef-88ec-b29998e5889f",
    "createdAt": "2026-12-14T14:00:00.123456Z",
    "expiresAt": "2026-12-16T14:00:00.123456Z"
  }
}
```

- `status` es el estado de la **invitación**, no el de la entrega del correo.
- `invitedBy` es el UUID interno de User Service, nunca el `sub` de Keycloak.
- Las fechas son `Instant` en ISO-8601 UTC y conservan los nanosegundos del `Timestamp`.
- Nunca se devuelven el token, su hash, material cifrado (ciphertext, nonce, AAD o clave), el enlace de invitación, el payload del outbox ni datos SMTP.

### Errores

| Escenario | gRPC | HTTP | `message` / `data` |
|---|---|---|---|
| Invitación creada | `OK` | 201 | `Invitación registrada correctamente` |
| `Authorization` ausente o vacío | — (no se llama a Company Service) | 401 | `Se requiere autenticación` |
| JWT inválido, expirado, con firma o issuer incorrectos | `UNAUTHENTICATED` | 401 | `Se requiere autenticación` |
| Cuerpo ausente, JSON mal formado o no es un objeto | — | 400 | `Error de validación` / `body: ...` |
| `Content-Type` distinto de JSON | — | 415 | `Tipo de contenido no soportado` |
| `companyId`, `email` o `role` inválidos, o campos no permitidos | — (validación en el Gateway) o `INVALID_ARGUMENT` | 400 | `Error de validación` / `campo: mensaje; ...` |
| Rol `OWNER` solicitado | `INVALID_ARGUMENT` | 400 | Detalle del dominio |
| Autoinvitación | `INVALID_ARGUMENT` | 400 | `No puede invitarse a sí mismo` |
| Usuario inactivo o con correo no verificado | `PERMISSION_DENIED` | 403 | `No se pudo procesar la solicitud` |
| Sin membresía, membresía suspendida, sin `MEMBERS_INVITE`, empresa inexistente | `PERMISSION_DENIED` | 403 | ídem (no revela si la empresa existe) |
| Rol no delegable | `PERMISSION_DENIED` | 403 | ídem |
| Perfil de usuario sin aprovisionar (no se ejecutó `BootstrapUser`) | `NOT_FOUND` | 404 | ídem |
| Invitación pendiente vigente para ese correo | `ALREADY_EXISTS` | 409 | ídem |
| User Service no disponible | `UNAVAILABLE` | 503 | ídem |
| Deadline gRPC excedido | `DEADLINE_EXCEEDED` | 504 | ídem |
| Error inesperado (incluidos persistencia y outbox) | `INTERNAL` | 500 | ídem; sin SQL ni nombres de restricciones |

El mapeo lo hace el `ErrorMapper` compartido, sin cambios. Solo `INVALID_ARGUMENT` incluye el detalle (`data`). El resto de los códigos usa un mensaje genérico, así que el 403 y el 409 no explican el motivo. Es el comportamiento existente para todos los endpoints.

## Contrato gRPC (`company.proto`)

Se añadió una operación al servicio existente. `CreateCompany`, sus mensajes y sus números de campo no cambian, así que el cambio es retrocompatible.

```protobuf
import "google/protobuf/timestamp.proto";

service CompanyService {
  rpc CreateCompany(CreateCompanyRequest) returns (CompanyResponse);
  rpc CreateInvitation(CreateInvitationRequest) returns (CompanyInvitationResponse);
}

enum CompanyRole {
  COMPANY_ROLE_UNSPECIFIED = 0;  COMPANY_ROLE_OWNER = 1;  COMPANY_ROLE_ADMIN = 2;
  COMPANY_ROLE_BILLER = 3;       COMPANY_ROLE_CASHIER = 4; COMPANY_ROLE_PURCHASING_MANAGER = 5;
  COMPANY_ROLE_ACCOUNTANT = 6;   COMPANY_ROLE_VIEWER = 7; COMPANY_ROLE_SELLER = 8;
}

enum InvitationStatus {
  INVITATION_STATUS_UNSPECIFIED = 0; INVITATION_STATUS_PENDING = 1; INVITATION_STATUS_ACCEPTED = 2;
  INVITATION_STATUS_EXPIRED = 3;     INVITATION_STATUS_REVOKED = 4;
}

message CreateInvitationRequest { int64 company_id = 1; string email = 2; CompanyRole role = 3; }

message CompanyInvitationResponse {
  string id = 1; int64 company_id = 2; string email = 3; CompanyRole role = 4;
  InvitationStatus status = 5; string invited_by = 6;
  google.protobuf.Timestamp created_at = 7; google.protobuf.Timestamp expires_at = 8;
}
```

- Los valores de los enums llevan prefijo. En proto3 comparten ámbito con los demás enums del paquete, y el paquete de empresas crecerá (por ejemplo, con un estado de membresía). `user.proto` usa valores sin prefijo; aquí se eligió el estilo que evita colisiones futuras.
- `CompanyInvitationGrpcMapper` traduce los enums con `switch` explícitos. Nunca se usan `ordinal()` ni `valueOf` entre enums. `UNSPECIFIED` y `UNRECOGNIZED` se rechazan con `INVALID_ARGUMENT`. OWNER se traduce y `CompanyInvitationService` lo rechaza.
- El mensaje de solicitud no tiene `invited_by` y el de respuesta no tiene secretos. Ambas cosas están verificadas en las pruebas mediante el descriptor.

## Flujo y componentes

```text
Postman / Frontend
   │ POST /companies/{id}/invitations   Authorization: Bearer <JWT>
   ▼
Gateway Service ─ CompanyInvitationGatewayController
   │ 401 si falta Authorization · 400 si la forma es inválida (no llama a Company Service)
   │ CompanyServiceClient.createInvitation  (canal compartido, deadline company.grpc.timeout,
   │                                         metadata authorization = header original, sin reintentos)
   ▼
Company Service ─ GrpcAuthenticationInterceptor  (JwtDecoder: firma JWKS, issuer, expiración)
   ▼
CompanyGrpcService.createInvitation
   │ CompanyInvitationGrpcMapper.toCommand        (forma; INVALID_ARGUMENT antes de llamar a User Service)
   ▼
CompanyInvitationFacade                            (rechaza ejecutarse dentro de una transacción)
   │ CurrentUserResolver.resolve() ──gRPC + JWT original──▶ User Service.GetCurrentUser
   │      → UUID interno, ACTIVE, correo verificado
   ▼
CompanyInvitationService.createInvitation          (@Transactional)
   │ BEGIN
   │   membresía ACTIVE + MEMBERS_INVITE en ESTA empresa → política de delegación → autoinvitación
   │   → pendiente previa → token → INSERT company_invitations → cifrado → INSERT outbox_events
   │ COMMIT
   ▼
CompanyInvitationGrpcMapper.toResponse → onNext + onCompleted → HTTP 201

   … asíncrono, sin relación con la respuesta HTTP:
OutboxPublisher ─▶ Kafka (company.invitation.delivery.v1) ─▶ Notification Service
   (Inbox, idempotente) ─▶ Notification PENDING ─▶ NotificationDeliveryWorker ─▶ Mailpit ─▶ SENT
```

### Secuencia

```text
Cliente      Gateway            Company Service                User Service    PostgreSQL
  │ POST ──────▶│                     │                             │              │
  │             │ CreateInvitation ──▶│ valida JWT (interceptor)    │              │
  │             │  (authorization)    │ valida forma                │              │
  │             │                     │ GetCurrentUser(JWT) ───────▶│              │
  │             │                     │◀──────────── UUID interno ──│              │
  │             │                     │ BEGIN ───────────────────────────────────▶│
  │             │                     │ autoriza, inserta invitación + outbox ───▶│
  │             │                     │ COMMIT ──────────────────────────────────▶│
  │             │◀── CompanyInvitationResponse                      │              │
  │◀── 201 ─────│                     │                             │              │
```

## Autenticación

- **Gateway Service no valida el JWT.** No tiene Spring Security. Solo comprueba que el header `Authorization` exista y lo reenvía tal cual como metadata gRPC `authorization`, con la misma estrategia que `POST /companies`. No genera tokens ni usa credenciales propias, y no lo registra en los logs.
- **Company Service valida el JWT** en `GrpcAuthenticationInterceptor`: firma contra el JWKS de Keycloak, issuer y expiración. Lo hace el `JwtDecoder` de la librería `security`, igual que en `CreateCompany`. La audiencia sigue la política existente de esa librería; no se añadió ninguna validación nueva en esta etapa.
- `CurrentUserResolver` propaga el JWT original a `GetCurrentUser`, donde User Service lo valida de nuevo. El actor es el UUID interno devuelto, y se exige que el usuario esté ACTIVE y con el correo verificado. No hay aprovisionamiento automático (lazy provisioning): si el perfil no existe, se responde 404 y el usuario debe ejecutar `POST /users/me/bootstrap`.
- Cabeceras como `X-User-Id`, `X-Company-Role` o `X-Invited-By` no se leen en ningún punto.
- La llamada a User Service ocurre **antes** de abrir la transacción. `CompanyInvitationFacade` falla si se la invoca dentro de una.

## Autorización

Toda la autorización ocurre en Company Service, en `CompanyInvitationService`. El Gateway no tiene ninguna matriz RBAC, y los roles globales de Keycloak no intervienen.

- Membresía ACTIVE del actor **en la empresa de la ruta**, con `MEMBERS_INVITE`.
- Política de delegación (`CompanyRoleDelegationPolicy`, sin cambios):

| Actor | Roles delegables |
|---|---|
| OWNER | ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER |
| ADMIN | BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER |
| Otros | Ninguno |

- OWNER nunca es asignable (400). La autoinvitación se rechaza (400).
- Las empresas sin membresía y las inexistentes devuelven el mismo 403, así que no se revela si una empresa existe.

## Transactional Outbox y procesamiento asíncrono

La exposición no cambia las garantías:

- La invitación y su `OutboxEvent` se guardan en la misma transacción. Si falla el outbox, no queda invitación (probado con un trigger que rechaza el INSERT en `outbox_events`).
- Ni el Gateway, ni `CompanyGrpcService`, ni `CompanyServiceClient` publican en Kafka o llaman a Notification Service.
- La respuesta se emite tras el commit, sin esperar a Kafka, a Notification Service ni a Mailpit.

Estados tras una entrega completa:

```text
CompanyInvitation: PENDING      (sigue pendiente hasta que el destinatario la acepte)
OutboxEvent:       PUBLISHED
InboxEvent:        PROCESSED
Notification:      SENT         (= aceptado por el servidor SMTP; en desarrollo, por Mailpit)
```

`SENT` significa que el servidor SMTP aceptó el mensaje, no que haya llegado al buzón. El destinatario no recibe membresía y no se crean cuentas de Keycloak ni perfiles de User Service.

## Duplicados, concurrencia y reintentos

- El índice parcial `uk_company_invitations_pending_email (company_id, email) WHERE status = 'PENDING'` garantiza como máximo una invitación pendiente por empresa y correo. La garantía se mantiene entre varias instancias del Gateway y de Company Service. Está probado con 8 llamadas gRPC concurrentes contra PostgreSQL real: una responde `OK`, el resto `ALREADY_EXISTS`, y no quedan eventos huérfanos.
- No se usan `synchronized`, Redis ni Idempotency-Key.
- **Resultado desconocido.** `CreateInvitation` es una escritura y ni `CompanyServiceClient` ni el Gateway la reintentan. Un `DEADLINE_EXCEEDED` (504), un `UNAVAILABLE` o una desconexión del cliente **no garantizan rollback**: la invitación pudo confirmarse antes. Si el cliente reintenta la misma solicitud, recibe 409 en lugar de crear un duplicado. Para saber si la invitación existe hará falta el futuro endpoint de consulta.
- Si el cliente HTTP cancela la solicitud, el Gateway cancela la llamada gRPC. Esto no deshace una transacción ya confirmada.

## Prevención de abuso

Este endpoint provoca el envío de un correo. Medidas actuales:

- Autenticación obligatoria.
- Autorización empresarial: solo OWNER y ADMIN tienen `MEMBERS_INVITE`.
- Validación del destinatario.
- Rechazo de pendientes duplicadas.
- Límite de tamaño del cuerpo de los codecs de WebFlux (256 KB por defecto).

**No hay límites de frecuencia ni cuotas por actor o por empresa.** No existe infraestructura de rate limiting que reutilizar, y no se creó una en esta etapa. Deberán implementarse antes de habilitar el envío de correos reales. El entorno actual no está preparado para producción.

## Observabilidad

- El Gateway registra `companyId`, el estado HTTP, el código gRPC y la duración.
- Company Service registra `companyId`, el código de error o el `invitationId` y la duración. `CompanyInvitationService` ya registraba `invitationId`, `companyId`, `role` y `eventId`.
- No se registran `Authorization`, JWT, tokens, hashes, claves, ciphertext, AAD, enlaces ni correos. Los DTO de comando y resultado omiten el correo en su `toString()`.

## Configuración

Se reutiliza la configuración existente, sin canales ni puertos nuevos:

| Propiedad | Dónde | Uso |
|---|---|---|
| `company.grpc.target` / `company.grpc.timeout` | `config-data/gateway-service.yml` | Canal y deadline de `CompanyServiceClient`, compartidos con `CreateCompany` |
| `user.grpc.target` / `user.grpc.timeout` | `config-data/company-service.yml` | `CurrentUserResolver` |
| Issuer y JWKS de Keycloak | `config-data/company-service.yml` | `JwtDecoder` del interceptor gRPC |

El Gateway se comunica solo con Company Service para esta operación y no tiene rutas hacia Notification Service.

Cambios de build: el Gateway añade `spring-boot-starter-validation` y la librería `validation` (para `@ValidEmail`), y su Dockerfile instala `libraries/validation` antes de compilar. Las librerías `company-contract` y `grpc-communication` se reinstalan en cada build de imagen. No se cambiaron versiones de protobuf, grpc-java, Spring Boot ni Java.

## Prueba con Postman

La colección `docs/SaniGest.postman_collection.json` incluye la carpeta **Invitaciones**. La autenticación es la misma de la colección: Authorization Code + PKCE con el cliente `sanigest-postman` (ver [postman.md](postman.md)). No se habilitan Direct Access Grants y la colección no contiene tokens.

| Variable | Valor |
|---|---|
| `base_url` | `http://localhost:8082` (Gateway; cumple la función de `gateway_base_url`) |
| `company_id` | La guarda *Crear empresa → 201* |
| `invited_email` | La genera *Crear invitación → 201*: `accountant+<marca>@example.com` |
| `invitation_id` | La guarda *Crear invitación → 201* a partir de `data.id` |

El access token lo gestiona la autenticación OAuth 2.0 de la colección, no una variable versionada.

Orden de ejecución: **Usuarios → Inicializar perfil**, **Empresas → Crear empresa → 201** y, después, la carpeta **Invitaciones**:

| Petición | Esperado |
|---|---|
| Crear invitación | 201. Valida `id`, `companyId`, `email`, `role = ACCOUNTANT`, `status = PENDING`, `invitedBy` y la ausencia de token o hash, y guarda `invitation_id` |
| Invitación pendiente duplicada | 409 |
| Rol OWNER | 400 |
| Rol desconocido | 400, con el detalle `role:` |
| Campos no permitidos | 400: `invitedBy` y `status` rechazados |
| Sin token | 401 |

## Prueba manual de extremo a extremo (Postman → Mailpit)

Use solo direcciones ficticias. Ejemplo: actor `owner@example.com`, destinatario `accountant@example.com`, empresa *Comercial del Caribe SRL*, rol `ACCOUNTANT`.

1. `docker compose up -d --build`. Compruebe que `notification-service` está *healthy* y que, en Mailpit, no hay relay ni forwarding configurados (`MP_SMTP_RELAY_*` y `MP_SMTP_FORWARD_*` deben estar ausentes).
2. En Postman, **Get New Access Token**: registre al actor en Keycloak y verifique su correo en Mailpit (`http://localhost:8025`).
3. **Inicializar perfil** (BootstrapUser) y **Crear empresa → 201**. El actor queda como OWNER:

   ```bash
   docker compose exec company-db psql -U <usuario> -d <base> -c \
     "SELECT role, status FROM company_memberships WHERE company_id = <company_id>;"
   ```

4. **Crear invitación → 201**.
5. Verifique en las bases de datos (sin seleccionar `token_hash` ni el payload):

   ```sql
   -- company-db
   SELECT id, email, role, status, invited_by, expires_at FROM company_invitations WHERE id = '<invitation_id>';
   SELECT status, attempts, published_at FROM outbox_events WHERE aggregate_id = '<invitation_id>';   -- PUBLISHED
   -- notification-db
   SELECT status FROM inbox_events ORDER BY received_at DESC LIMIT 1;                                 -- PROCESSED
   SELECT status, attempts FROM notifications ORDER BY created_at DESC LIMIT 1;                       -- SENT
   ```

   Ajuste los nombres de las columnas a [notification-inbox.md](notification-inbox.md) y [notification-delivery-worker.md](notification-delivery-worker.md).
6. En Mailpit, compruebe:
   - el destinatario `accountant+…@example.com`;
   - el remitente `SaniGest <notifications@sanigest.local>`;
   - el nombre de la empresa;
   - el rol mostrado como **Contador**;
   - la fecha de expiración;
   - el botón de aceptación;
   - que existe una versión de texto plano.

   **No copie el enlace ni el token en evidencias ni en documentación.** El enlace apunta al futuro frontend, que todavía no existe; la aceptación se prueba con Postman (`POST /invitations/{invitationId}/accept`, ver [company-invitation-accept-api.md](company-invitation-accept-api.md)). No se creó una página temporal y no se acepta nada mediante GET.
7. Compruebe que el destinatario no tiene membresía (`SELECT count(*) FROM company_memberships WHERE company_id = <id>` sigue en 1) y que no se creó ningún usuario.

## Escenarios de resiliencia

Ejecútelos solo en un entorno local de pruebas.

| Escenario | Procedimiento | Esperado |
|---|---|---|
| Kafka caído | `docker compose stop kafka`, crear invitación, `docker compose start kafka` | 201 tras el commit. Invitación PENDING y evento PENDING/FAILED en el outbox con reintentos. Al volver Kafka, el evento pasa a PUBLISHED y el correo llega. |
| Notification Service caído | `docker compose stop notification-service`, crear invitación, arrancarlo | 201. Evento PUBLISHED, que espera en Kafka. Al arrancar, el Inbox lo procesa y se envía el correo. |
| Mailpit caído | `docker compose stop mailpit`, crear invitación, arrancarlo | 201. Notification creada; el worker reintenta según su política, sin ningún destino externo. Si se recupera dentro de los intentos y la invitación sigue vigente, se envía. |
| Respuesta perdida tras el commit | Reintentar la misma solicitud (o bajar `COMPANY_GRPC_TIMEOUT` para forzar un 504) | El reintento devuelve 409 y hay una sola invitación PENDING. Probado en `CompanyInvitationGrpcIntegrationTest.retryAfterAnUnknownOutcomeGetsAConflictInsteadOfADuplicate`. |

## Pruebas automatizadas

| Prueba | Cubre |
|---|---|
| `CompanyServiceClientTest` (grpc-communication) | Request, metadata `authorization`, deadline, canal reutilizado, propagación de errores, `DEADLINE_EXCEEDED`, sin reintentos, `CreateCompany` intacto |
| `CompanyInvitationGrpcMapperTest` | Roles en ambos sentidos, `UNSPECIFIED`/`UNRECOGNIZED`, estados, UUID, `Timestamp` con nanosegundos, contrato sin secretos |
| `CompanyGrpcServiceCreateInvitationTest` | Éxito, identidad interna, errores de identidad y de negocio, persistencia y outbox → `INTERNAL`, una sola señal terminal |
| `CompanyInvitationGrpcIntegrationTest` (PostgreSQL real, gRPC real, User Service simulado) | TC-01 a TC-06: creación, autenticación, aislamiento entre empresas, membresía suspendida, delegación, atomicidad, concurrencia y reintento tras un resultado desconocido |
| `CompanyInvitationGatewayControllerTest` | 201 y `ApiResponse`, ruta, propagación de `Authorization`, validaciones, campos no permitidos, 415, mapeo de errores, 504, no bloqueo y cancelación, ausencia de secretos |

## Limitaciones y requisitos pendientes de producción

- Sin rate limiting ni cuotas por actor o empresa (ver *Prevención de abuso*).
- El Gateway no valida JWT. Toda la autenticación depende de Company Service, y las validaciones de forma del Gateway pueden responder 400 antes de que un JWT inválido se detecte (401).
- Los canales gRPC usan texto plano (`InsecureChannelCredentials`) y el JWT del usuario viaja sin TLS dentro de la red de Docker. Antes de producción hacen falta TLS o mTLS entre servicios, validación de audiencia por servicio y autenticación de servicio a servicio.
- No existe Idempotency-Key: el cliente no puede distinguir un 409 «es mi propia solicitud anterior» de uno «ya existía».
- No se detecta si el destinatario ya es miembro (ver [company-invitations.md](company-invitations.md)).
- 403 y 409 devuelven un mensaje genérico (comportamiento de `ErrorMapper`).
- Mailpit es el único destino SMTP. No deben configurarse proveedores reales.
