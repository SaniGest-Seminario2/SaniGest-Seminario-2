# Transactional Outbox en Company Service

Este documento describe cómo Company Service registra eventos de dominio de forma atómica con sus cambios de negocio y cómo protege el token de invitación que necesitará el futuro Notification Service.

**Qué hay implementado:**
- El registro de eventos en `outbox_events`.
- El primer caso de uso: `company.invitation.created.v1`.
- El publicador (reclamación con `FOR UPDATE SKIP LOCKED`, leases, reintentos y publicación en Kafka), descrito en [company-outbox-publisher.md](company-outbox-publisher.md).

**Qué no hay implementado:**
- Consumidores Kafka.
- DLT.
- Notification Service.
- Envío de correos.

> **Un evento `PENDING` no significa que el correo se haya enviado.** Solo significa que la invitación y su evento quedaron confirmados juntos en PostgreSQL. Tampoco `PUBLISHED` lo significa: solo indica que Kafka confirmó el mensaje.

## Problema: escritura dual

Si el servicio guardara la invitación en PostgreSQL y luego publicara en Kafka, podría pasar cualquiera de estas dos cosas:

- La invitación se confirma y la publicación falla, con lo que nunca se entrega.
- La publicación se hace y la transacción después se revierte, con lo que se entrega una invitación que no existe.

No se usan ni transacciones distribuidas, ni XA/2PC, ni publicaciones dentro de la transacción de negocio.

## Solución: Transactional Outbox

El evento se guarda como una fila de `outbox_events` en **la misma transacción** que la invitación. Si cualquier paso falla, PostgreSQL revierte las dos escrituras. En una etapa posterior, un publicador independiente leerá los eventos pendientes y los enviará a Kafka.

```
Cliente        CompanyInvitationService            OutboxEventService          PostgreSQL
  |  create()             |                               |                        |
  |---------------------->|  BEGIN (@Transactional)       |                        |
  |                       |------------------------------------------------------->|
  |                       |  validaciones, RBAC, delegación, expiración previa     |
  |                       |  INSERT company_invitations (token_hash)               |
  |                       |------------------------------------------------------->|
  |                       |  cifrar rawToken (AES-256-GCM, AAD del evento)         |
  |                       |  append(OutboxMessage)  ----->| MANDATORY: exige tx    |
  |                       |                               | serializar JSON        |
  |                       |                               | INSERT outbox_events   |
  |                       |                               |----------------------->|
  |                       |  COMMIT  (o ROLLBACK de ambas filas)                   |
  |                       |------------------------------------------------------->|
  |<-- CreatedCompanyInvitation (sin token)               |                        |

(futuro) OutboxPublisher -- SELECT ... PENDING --> Kafka  company.invitation.delivery.v1
```

### Límites transaccionales

- `CompanyInvitationService.createInvitation` es `@Transactional` y abre la única transacción.
- `OutboxEventService.append` usa `Propagation.MANDATORY`: si no hay una transacción activa, lanza `IllegalTransactionStateException` y no escribe nada. Por diseño no se usan `REQUIRES_NEW`, `@Async` ni `AFTER_COMMIT`.
- Cifrado y serialización ocurren dentro de la transacción, antes del `INSERT`, y no hacen llamadas remotas. Si cualquiera de los dos falla, se lanza `ServiceException(INTERNAL)` con un mensaje genérico y se revierte la invitación.
- `saveAndFlush` hace que las violaciones de restricciones del outbox aparezcan dentro del método y reviertan toda la operación.

## Modelo `OutboxEvent`

```
company_invitations 1 ─── 1 outbox_events   (relación lógica, sin FK)
  id (uuid) ◄─────────── aggregate_id = invitationId, aggregate_type = 'COMPANY_INVITATION'

outbox_events
  id               uuid PK            = eventId (asignado por la aplicación)
  aggregate_type   varchar(100)       COMPANY_INVITATION
  aggregate_id     varchar(100)       invitationId
  event_type       varchar(150)       company.invitation.created
  event_version    int  > 0           1
  topic            varchar(249)       company.invitation.delivery.v1
  partition_key    varchar(200)       invitationId
  payload          jsonb (objeto)     CompanyInvitationCreatedEvent
  status           varchar(20)        PENDING | PROCESSING | PUBLISHED | FAILED
  attempts         int  >= 0
  next_attempt_at  timestamptz
  created_at       timestamptz
  updated_at       timestamptz
  published_at     timestamptz        solo con PUBLISHED
  last_error       varchar(1000)      código de error saneado
  locked_by        varchar(100)       solo con PROCESSING
  locked_until     timestamptz        solo con PROCESSING
  claim_id         uuid               solo con PROCESSING; fencing token de cada reclamación
  version          bigint             bloqueo optimista
```

No hay clave foránea hacia `company_invitations`. La tabla es genérica para cualquier agregado, y el evento debe sobrevivir a cambios posteriores de la invitación.

### Estados

```
PENDING ──(claim)──► PROCESSING ──► PUBLISHED
   ▲                      │
   └──── reintento ◄──────┤
                          └──► FAILED (agotados los reintentos o error permanente)
```

El caso de uso de negocio solo crea eventos `PENDING`, con `attempts = 0` y `next_attempt_at = created_at`. Las transiciones las aplica el publicador (ver [company-outbox-publisher.md](company-outbox-publisher.md)).

### Restricciones e índices (`db/outbox-events.sql`)

Hibernate (`ddl-auto: update`) crea la tabla. Después, el script idempotente añade lo que Hibernate no expresa. Se ejecuta en cada arranque gracias a `defer-datasource-initialization`.

| Objeto | Definición | Propósito |
|---|---|---|
| `outbox_events_pkey` | `PRIMARY KEY (id)` | Un evento por `eventId`. |
| `outbox_events_status_check` | Valores del enum (Hibernate) | Solo estados válidos. |
| `ck_outbox_events_attempts` | `attempts >= 0` | Contador coherente. |
| `ck_outbox_events_event_version` | `event_version > 0` | Versión válida. |
| `ck_outbox_events_payload_object` | `jsonb_typeof(payload) = 'object'` | El payload es un objeto JSON. |
| `ck_outbox_events_published` | `PUBLISHED` ⇔ `published_at IS NOT NULL` | Coherencia de la publicación. |
| `ck_outbox_events_lease` | `PROCESSING` ⇔ `locked_by` y `locked_until` no nulos | Coherencia del lease. |
| `uk_outbox_invitation_delivery` | `UNIQUE (aggregate_id, payload #>> '{data,expiresAt}') NULLS NOT DISTINCT WHERE aggregate_type='COMPANY_INVITATION' AND event_type='company.invitation.created'` | Un solo evento de entrega por invitación y vigencia. La creación y cada reenvío (token rotado, vigencia renovada) usan `company.invitation.created` v1 con su propio `eventId`; Notification deduplica por `eventId`, así que un mismo evento nunca genera dos notificaciones; el número de correos que llegan **no** está garantizado (ver «Garantías»). Sustituye a `uk_outbox_invitation_created` (un evento por invitación), que el script elimina. |
| `idx_outbox_pending_events` | `(next_attempt_at, created_at, id) WHERE status='PENDING'` | Lectura futura de los pendientes vencidos en orden. |
| `idx_outbox_processing_lease` | `(locked_until) WHERE status='PROCESSING'` | Recuperar los leases expirados. |
| `idx_outbox_aggregate` | `(aggregate_type, aggregate_id)` | Trazabilidad por agregado. |

Las restricciones CHECK se recrean con `DROP CONSTRAINT IF EXISTS …, ADD CONSTRAINT …` en una sola sentencia. El script no borra datos ni tablas.

## Contrato `company.invitation.created.v1`

El contrato vive en la librería `libraries/company-event-contract`, paquete `com.sanigest.contract.company.event`. Así, Notification Service no dependerá de las clases internas de Company Service. Ejemplo con valores ficticios:

```json
{
  "eventId": "3f1c2a7e-9b4d-4e1a-8c55-0d6f2b7a9e10",
  "eventType": "company.invitation.created",
  "eventVersion": 1,
  "occurredAt": "2026-12-13T15:04:05.123456Z",
  "aggregateType": "COMPANY_INVITATION",
  "aggregateId": "8a6e0f3b-1c2d-4e5f-9a8b-7c6d5e4f3a2b",
  "data": {
    "invitationId": "8a6e0f3b-1c2d-4e5f-9a8b-7c6d5e4f3a2b",
    "companyId": 42,
    "companyName": "Empresa Ejemplo S.R.L.",
    "recipientEmail": "persona@example.com",
    "role": "ACCOUNTANT",
    "invitedBy": "5b2e9c1d-0a3f-4b6e-8d7c-1e2f3a4b5c6d",
    "expiresAt": "2026-12-20T15:04:05.123456Z"
  },
  "protectedToken": {
    "algorithm": "AES-256-GCM",
    "keyId": "invitation-key-v1",
    "nonce": "q83vEjRWeJASNFZ4",
    "ciphertext": "ZmljdGljaW8tY2lmcmFkby15LXRhZy1kZS1lamVtcGxvLW5vLXJlYWw="
  }
}
```

| Concepto | Valor | Uso |
|---|---|---|
| `eventType` | `company.invitation.created` | Semántica del evento y discriminador para el consumidor. |
| `eventVersion` | `1` | Versión del esquema del payload. Un cambio incompatible exige `v2` y no se modifica `v1`. |
| Nombre lógico | `company.invitation.created.v1` | Tipo y versión juntos, para documentación y trazas. |
| Topic | `company.invitation.delivery.v1` (`company.outbox.topics.invitation-delivery`) | Canal de entrega. Es restringido porque transporta material cifrado. |
| Partition key | `invitationId` | Mantiene el orden por invitación (creación, reenvío y revocación futuros). |
| `eventId` | UUID aleatorio, igual a `outbox_events.id` | Identificador estable para la idempotencia del consumidor. No cambia entre reintentos. |

Notas sobre el contrato:

- Las fechas se serializan en ISO-8601 UTC con microsegundos, nunca como números.
- La serialización usa un `JsonMapper` de Jackson 3 propio del outbox, independiente del mapper web.
- Las pruebas verifican que un consumidor con Jackson 2 (`ObjectMapper` + `JavaTimeModule`, como `kafka-messaging`) lee el payload y descifra el token.
- `toString()` del evento y de sus partes nunca muestra el correo, el nonce ni el ciphertext.

## Contrato `company.invitation.closed.v1`

Se registra en el outbox, en la misma transacción, cada vez que una invitación pasa a un estado terminal: `REVOKED`, `ACCEPTED` o `DECLINED`. Un reintento idempotente que no cambia el estado (revocar o rechazar dos veces, o repetir la aceptación del mismo usuario) no registra un segundo evento. La expiración no emite evento: Notification Service la resuelve con el `expiresAt` del evento de entrega.

```json
{
  "eventId": "…", "eventType": "company.invitation.closed", "eventVersion": 1,
  "occurredAt": "2026-12-15T10:00:00Z", "aggregateType": "COMPANY_INVITATION", "aggregateId": "<invitationId>",
  "data": { "invitationId": "<invitationId>", "companyId": 10, "reason": "REVOKED" }
}
```

- Mismo topic (`company.invitation.delivery.v1`) y misma clave de partición (`invitationId`) que los eventos de entrega.
- No lleva correo, token ni material cifrado.
- Despliegue: Notification Service debe actualizarse **antes** que Company Service. Una versión anterior no reconoce el tipo y manda el evento a cuarentena (`UNSUPPORTED_EVENT_TYPE`) sin bloquear la partición.

## Versión de entrega y obsolescencia

`data.expiresAt` funciona como versión de entrega de una invitación:

- `uk_outbox_invitation_delivery` impide dos eventos con la misma vigencia.
- Cada reenvío fija una vigencia **estrictamente mayor** que la anterior, aunque el TTL configurado se haya acortado entretanto (`InvitationManagementService.resend`).

Notification Service ([notification-inbox.md](notification-inbox.md#9-bis-obsolescencia-de-correos-de-invitación)) usa ambas señales:

- **Supersesión:** un evento de entrega con vigencia mayor cancela los correos aún no iniciados de vigencias anteriores. Uno con vigencia menor que llegue tarde nace `CANCELLED`.
- **Cierre:** `company.invitation.closed` cancela los correos aún no iniciados. Un evento de entrega de una invitación cerrada nace `CANCELLED`. El cierre es definitivo, porque reincorporarse exige una invitación nueva con otro id, así que el orden de llegada no importa.

Ninguna de las dos señales consulta la base de Company Service.

## Garantías

| Garantía | Nivel |
|---|---|
| Un cambio de negocio y su evento se confirman o se descartan juntos | Atómico (misma transacción) |
| Publicación en Kafka | At-least-once (reintentos con backoff; el mismo `eventId`) |
| Un `eventId` genera como máximo una notificación | Exactamente una vez en Notification DB (inbox idempotente) |
| Un correo obsoleto (cerrado o reemplazado) no se envía si la cancelación llega antes del inicio de SMTP | Garantizado; cancelar y empezar el envío se serializan sobre la fila |
| Un correo cuyo SMTP ya empezó | No se puede retirar; su enlace deja de servir porque Company Service rechaza aceptar una invitación terminal o con token rotado |
| Número de correos recibidos por el destinatario | **Sin garantía de «exactamente uno»**: un fallo entre la aceptación SMTP y el registro deja `DELIVERY_UNKNOWN` sin reenvío automático, y un correo ya iniciado no se cancela |

La autorización nunca depende del correo: aceptar exige el token vigente y el correo verificado actual del usuario.

## Protección del token

El enlace necesita el token original, y `company_invitations` solo guarda su hash SHA-256. Por eso el token viaja cifrado en el evento y en ningún otro sitio:

- **Algoritmo:** AES-256-GCM del JDK (`AES/GCM/NoPadding`), con nonce aleatorio de 12 bytes (`SecureRandom`) por cifrado y tag de 128 bits. El ciphertext incluye el tag.
- **AAD v1:** vincula el ciphertext al evento. Si se altera cualquiera de los campos, el descifrado falla, lo que impide copiar un token a otro evento o a otro destinatario. Cada campo se codifica como longitud de 4 bytes big-endian seguida de sus bytes UTF-8, en este orden:
  1. `sanigest:company.invitation.token:aad:v1`
  2. `eventId`
  3. `invitationId`
  4. `companyId` (decimal)
  5. `recipientEmail` (normalizado)
  6. `eventType`
  7. `eventVersion` (decimal)
  8. `role`
  9. `expiresAt` (ISO-8601 instantáneo)

  El consumidor reconstruye la AAD con `InvitationEncryptionContext.of(event)` y descifra con `InvitationTokenCipher.decrypt`.
- **Si el cifrado falla**, la creación se aborta con un error genérico. Nunca se recurre a guardar el token en texto plano.
- **El token no aparece en:**
  - La respuesta de `CreatedCompanyInvitation`.
  - Logs y mensajes de error.
  - `company_invitations`.
  - Ningún otro campo del outbox.

## Gestión de claves

- **Configuración:** `company.invitation.encryption.key-id` y `company.invitation.encryption.key`, con la clave en Base64 de exactamente 32 bytes. Se inyectan con `INVITATION_ENCRYPTION_KEY_ID` e `INVITATION_ENCRYPTION_KEY`.
- **Validación al arrancar:** `ConfiguredInvitationEncryptionKeyProvider` falla al arrancar si la clave falta, no es Base64 válido o no mide 32 bytes. El mensaje de error nunca incluye el valor. La clave no se genera automáticamente.
- **Dónde no hay claves reales:** en `application.yml`, `config-data`, Dockerfiles, `.env.example` ni Git. `compose.yml` exige la variable (`${INVITATION_ENCRYPTION_KEY:?…}`).
- **Desarrollo:** la clave se genera una vez con `openssl rand -base64 32` y se guarda en `.env` (ignorado por Git). Si se regenera, los eventos pendientes ya no se podrán descifrar.
- **Rotación:** cada `protectedToken` lleva su `keyId`. Company Service solo necesita la clave **activa**. Las anteriores se conservan, para descifrar, en Notification Service (`INVITATION_DECRYPTION_PREVIOUS_KEYS`). Procedimiento y criterios de retirada: [notification-invitation-decryption.md §6](notification-invitation-decryption.md#6-rotación-de-claves).
- **Producción:** una clave simétrica compartida en variables de entorno **no** es una arquitectura de gestión de secretos lista para producción. Como pasos intermedios, se puede usar Docker secrets o un configtree (`spring.config.import=configtree:/run/secrets/`). El destino es un KMS o Vault, con cifrado de sobre y permisos de solo cifrado para Company Service y de solo descifrado para Notification Service.
- **Alcance de la clave:** nunca debe llegar a Gateway, al frontend, a User Service ni a consumidores Kafka no autorizados.

## Publicador

Está documentado en [company-outbox-publisher.md](company-outbox-publisher.md). En resumen:

- **Entrega at-least-once:** los consumidores deben ser idempotentes por `eventId`.
- **Reclamación:** usa `FOR UPDATE SKIP LOCKED`, un lease y un `claim_id` como fencing token. Los leases vencidos se recuperan.
- **Envío:** publica el JSON almacenado tal cual con `MessagingService.publishSerialized`, sin reserializarlo ni descifrarlo, con clave `partition_key = invitationId`.
- **Errores:** `last_error` solo guarda códigos saneados.

## Retención y datos sensibles

- **Contenido sensible:** `outbox_events.payload` contiene el correo del destinatario y el token cifrado. El acceso a la tabla, a los backups y al topic debe restringirse.
- **Limpieza pendiente:** aún no hay limpieza. Habrá que definir un plazo para borrar o redactar los eventos `PUBLISHED`, o los vencidos, en particular `protectedToken`.
- **Topics de error:** un futuro DLT no debe exponer el payload a consumidores no autorizados.

## Limitaciones

- Notification Service consume los eventos y registra las notificaciones con Inbox Pattern ([notification-inbox.md](notification-inbox.md)), pero todavía no se envían correos.
- La clave ya se distribuye a Notification Service por variables de entorno (desarrollo). Falta la autorización separada de cifrado y descifrado, que requiere un KMS o Vault ([notification-invitation-decryption.md §7](notification-invitation-decryption.md#7-evolución-hacia-producción)).
- Faltan las ACL del topic.
- El script SQL ejecuta `ALTER TABLE` en cada arranque. Con tablas grandes, eso provoca un bloqueo breve y una revalidación; un sistema de migraciones lo evitaría.
