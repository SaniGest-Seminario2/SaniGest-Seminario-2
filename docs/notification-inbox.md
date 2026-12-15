# Notification Service: Inbox Pattern y consumidor Kafka idempotente

Este documento describe cómo Notification Service consume `company.invitation.delivery.v1` y registra las notificaciones de invitación de forma idempotente y atómica.

> **Alcance.** El servicio **consume, valida, deduplica y persiste**. El consumidor no descifra tokens (el descifrado interno, posterior y fuera del consumo, está en [notification-invitation-decryption.md](notification-invitation-decryption.md)), no usa plantillas y **no envía correos**. Que un `InboxEvent` esté `PROCESSED` significa que la notificación quedó registrada en Notification DB, **no que el correo se haya enviado**.

Documentos relacionados: [notification-service.md](notification-service.md), [company-outbox.md](company-outbox.md), [company-outbox-publisher.md](company-outbox-publisher.md) y [kafka-messaging](../libraries/kafka-messaging/README.md).

## 1. Outbox e Inbox

| | Outbox (Company Service) | Inbox (Notification Service) |
|---|---|---|
| Problema | Guardar un cambio y publicar un evento sin *dual write*. | Consumir un evento *at-least-once* sin repetir sus efectos. |
| Tabla | `outbox_events` en Company DB. | `inbox_events` en Notification DB. |
| Misma transacción que | La invitación. | La `Notification` y su `NotificationPayload`. |
| Garantía | El evento se publica si y solo si el cambio se confirmó, posiblemente más de una vez. | Los efectos de negocio de un `eventId` se aplican **una sola vez** en Notification DB. |

Juntos producen "efectos exactamente una vez" **dentro de Notification DB**. **No** garantizan un único envío SMTP (ver §13).

## 2. Componentes

```
 Kafka: company.invitation.delivery.v1  (clave = invitationId, cabecera event-id)
                    │
                    ▼
 ┌───────────────── kafka-messaging ─────────────────┐
 │ KafkaRecordSubscription (hilo propio, por topic)   │
 │  · poll → registros en orden por partición         │
 │  · handler OK      → commitSync(offset + 1)        │
 │  · handler lanza   → seek + pausa + backoff/jitter │
 └───────────────────────┬───────────────────────────┘
                         │ IncomingRecord (sin deserializar)
                         ▼
 ┌──────────── CompanyInvitationKafkaConsumer (SmartLifecycle) ────────────┐
 │ 1. KafkaRecordMetadata (topic, partición, offset, SHA-256 del mensaje)  │
 │ 2. EventValidator → ValidatedEvent | InvalidEventException(código)      │
 │ 3a. válido        → InboxEventService.process  (@Transactional)         │
 │ 3b. identificable → InboxEventService.reject   (@Transactional)         │
 │ 3c. no identific. → RejectedMessageService.quarantine (@Transactional)  │
 │ 4. devuelve (commit del offset) o lanza (reintento)                     │
 └───────────┬─────────────────────────────────────────────────────────────┘
             ▼ una transacción PostgreSQL
 ┌──────────────────────── InboxEventService ──────────────────────────────┐
 │ INSERT inbox_events … ON CONFLICT (consumer_name, event_id) DO NOTHING  │
 │   insertado → IncomingEventHandler (CompanyInvitationEventHandler)      │
 │                 → Notification (+ NotificationPayload) → PROCESSED      │
 │   existente → misma huella: DUPLICATE / REJECTED                        │
 │               otra huella:  CONFLICT (+ rejected_kafka_messages)        │
 └─────────────────────────────────────────────────────────────────────────┘
```

## 3. Identidad estable y fingerprint

- **Identidad:** `eventId` (UUID generado por Company Service al escribir el Outbox). Se repite idéntico en cada reentrega y en la cabecera `event-id`. Si la cabecera existe y no coincide con el payload, el mensaje se rechaza (`EVENT_ID_HEADER_MISMATCH`). La clave de deduplicación es `(consumer_name, event_id)`. `consumer_name` es la constante `notification-service:company-invitation-delivery`: otro consumidor lógico futuro tendrá su propia deduplicación.
- **No** se deduplica por offset, partición, `invitationId`, correo ni hash del texto JSON.
- **Fingerprint semántico** (`payload_fingerprint`). Detecta un mismo `eventId` con contenido distinto:
  - Algoritmo: SHA-256, en hexadecimal en minúsculas.
  - Etiqueta: `sanigest:inbox:company.invitation.created.v1:fingerprint:v1`, seguida de 17 campos en este orden: `eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId, invitationId, companyId, companyName, recipientEmail, role, invitedBy, expiresAt, protectedToken.algorithm, keyId, nonce, ciphertext`.
  - Cada elemento se codifica como longitud (4 bytes, big-endian) seguida de sus bytes UTF-8. Es la misma técnica que el AAD de la invitación: sin separadores que escapar ni ambigüedades.
  - Los valores se toman **después** de interpretar el JSON y normalizar los tipos: UUID en minúsculas, instantes en ISO-8601 UTC, enteros en decimal. El orden de las propiedades, los espacios, los escapes Unicode o la precisión de las fechas no cambian la huella.
  - No incluye metadatos de transporte: offset, partición, recepción.
  - Una canonicalización nueva implica una etiqueta nueva (`…:fingerprint:v2`).
- `raw_payload_sha256` (solo en cuarentena) es el SHA-256 del texto recibido. Identifica el mensaje exacto sin guardarlo.

## 4. Validación del contrato

El contenido no se considera confiable por venir de Kafka. `EventValidator`:

- **Lectura del JSON:**
  - Usa el árbol de Jackson 3, sin deserialización polimórfica ni nombres de clase en el mensaje.
  - Límites de lectura: profundidad 10, longitud de números y de cadenas, y tamaño máximo de 16 KiB (`max-message-bytes`).
  - Rechaza claves duplicadas y contenido después del objeto.
- **Validación por fases:**
  - Primero comprueba `eventId`, `eventType` y `eventVersion`.
  - Después los campos y sus tipos, y calcula la huella.
  - Por último aplica las reglas semánticas:
    - `aggregateType = COMPANY_INVITATION` y `aggregateId = invitationId`;
    - `companyId > 0`;
    - nombre de empresa de 150 caracteres como máximo y sin caracteres de control;
    - destinatario según `RecipientPolicy`;
    - rol dentro de `CompanyInvitationCreatedEvent.INVITABLE_ROLES` (**OWNER nunca**);
    - `expiresAt > occurredAt`.
- **Token protegido:** algoritmo `AES-256-GCM`, `keyId` con el formato `[A-Za-z0-9._:-]{1,100}`, nonce de 12 bytes y ciphertext de 17 a 1040 bytes, ambos en Base64 **canónico**. El token **no** se descifra.
- **Códigos de rechazo** (`last_error_code` y `error_code`):
  - Formato del mensaje: `MESSAGE_EMPTY`, `MESSAGE_TOO_LARGE`, `MESSAGE_LIMITS_EXCEEDED`, `MALFORMED_JSON`, `NOT_A_JSON_OBJECT`.
  - Campos: `MISSING_FIELD:<ruta>`, `INVALID_FIELD:<ruta>`, `INVALID_EVENT_ID`, `EVENT_ID_HEADER_MISMATCH`.
  - Tipo y versión: `UNSUPPORTED_EVENT_TYPE`, `UNSUPPORTED_EVENT_VERSION`.
  - Reglas semánticas: `INVALID_AGGREGATE_TYPE`, `AGGREGATE_ID_MISMATCH`, `INVALID_COMPANY_ID`, `INVALID_COMPANY_NAME`, `INVALID_RECIPIENT`, `ROLE_NOT_INVITABLE`, `INVALID_EXPIRATION`.
  - Token: `UNSUPPORTED_ALGORITHM`, `INVALID_KEY_ID`, `INVALID_NONCE`, `INVALID_CIPHERTEXT`.
  - Procesamiento: `EVENT_ID_CONFLICT`, `PERSISTENCE_REJECTED`, `NO_HANDLER`.
  - Los códigos nunca contienen valores del mensaje.

## 5. Modelo de datos (`db/inbox.sql`)

```
┌──────────────── inbox_events ────────────────┐      ┌──────────── notifications ────────────┐
│ PK id                       uuid             │      │ PK id                                  │
│    consumer_name   ┐ UNIQUE                  │      │    source_event_id  ◄┄┄┄ event_id      │
│    event_id        ┘ uk_inbox_events_        │┄┄┄┄┄►│    (relación lógica, sin FK)           │
│                      consumer_event          │      │    status PENDING | EXPIRED | …        │
│    event_type, event_version, source_service │      └───────────────┬────────────────────────┘
│    aggregate_type, aggregate_id              │                      │ 1 ─ 0..1  FK ON DELETE CASCADE
│    topic, partition_number, kafka_offset     │      ┌───────────────▼──── notification_payloads ┐
│    payload_fingerprint  char(64) hex         │      │ PK/FK notification_id                      │
│    status RECEIVED | PROCESSED | REJECTED    │      │       payload_version (1)                  │
│    occurred_at, received_at, processed_at    │      │       template_data  jsonb objeto NOT NULL │
│    last_error_code                           │      │       protected_data jsonb objeto NULL     │
│    created_at, updated_at, version           │      │       created_at, updated_at, version      │
└──────────────────────────────────────────────┘      └────────────────────────────────────────────┘

┌──────────────────── rejected_kafka_messages (cuarentena) ────────────────────┐
│ PK id · consumer_name, topic, partition_number, kafka_offset  UNIQUE         │
│ event_id (NULL si no se pudo leer) · error_code · payload_fingerprint (NULL)│
│ raw_payload_sha256 (NULL si vacío) · payload_bytes · record_timestamp        │
│ received_at · rejected_at        ─ sin columna para el payload ─             │
└──────────────────────────────────────────────────────────────────────────────┘
```

**Restricciones:** todas se crean con scripts idempotentes. Si ya existen, se eliminan y se vuelven a añadir; las filas existentes no se borran.

| Tabla | Restricción o índice | Garantiza |
|---|---|---|
| `inbox_events` | `uk_inbox_events_consumer_event (consumer_name, event_id)` | Deduplicación física, también con varias instancias. |
| | `ck_inbox_events_status`: `PROCESSED` ⇔ `processed_at`; `REJECTED` ⇔ `last_error_code`; `RECEIVED` sin ninguno de los dos | Estados coherentes. |
| | Checks de versión (> 0), partición y offset (≥ 0), textos no vacíos, huella `^[0-9a-f]{64}$`, fechas ordenadas | Datos de transporte y auditoría válidos. |
| `notification_payloads` | `fk_notification_payloads_notification` con `ON DELETE CASCADE` | Ningún payload (ni material cifrado) sin notificación. |
| | `jsonb_typeof(...) = 'object'`, versión > 0, fechas | Formato estable y versionado. |
| `rejected_kafka_messages` | `uk_rejected_kafka_messages_record (consumer_name, topic, partition_number, kafka_offset)` | Una entrada por registro Kafka, aunque se reintente. |
| | `idx_rejected_kafka_messages_event` (parcial, `event_id IS NOT NULL`) | Buscar los conflictos de un evento. |
| | Huellas hexadecimales, offset ≥ 0, `payload_bytes ≥ 0` | Sin datos arbitrarios. |
| `notifications` | `ck_notifications_dates` ahora admite `expires_at <= created_at` **solo** si `status = 'EXPIRED'` | Registrar invitaciones recibidas ya vencidas. |

`uk_notifications_source_delivery` sigue siendo una segunda barrera, pero no se usa como inbox.

## 6. Límite transaccional

Una sola transacción `@Transactional` de `InboxEventService.process`, con `REQUIRED` y aislamiento `READ COMMITTED`:

1. `INSERT INTO inbox_events … status RECEIVED … ON CONFLICT (consumer_name, event_id) DO NOTHING` (JdbcClient en la misma conexión que JPA).
2. Si se insertó una fila, el handler hace `saveAndFlush(Notification)` y `saveAndFlush(NotificationPayload)`.
3. `UPDATE inbox_events SET status='PROCESSED', processed_at=… WHERE id=… AND status='RECEIVED'`.
4. Commit.

- Ante cualquier excepción se hace rollback de **todo**: no quedan `InboxEvent`, `Notification` ni `NotificationPayload`. La reentrega lo procesa desde cero. No se usa `REQUIRES_NEW`, `@Async` ni transacciones distribuidas.
- **Concurrencia.** Si dos transacciones insertan el mismo `(consumer_name, event_id)`, PostgreSQL bloquea la segunda en el índice único hasta que la primera termina:
  - si la primera confirma, `ON CONFLICT DO NOTHING` devuelve 0 filas y la segunda lee la fila y responde `DUPLICATE`;
  - si la primera revierte, la segunda inserta y procesa.

  En ningún caso queda una transacción abortada por `unique_violation`. Se verificó con 8 transacciones simultáneas y con una transacción retenida en las dos variantes, commit y rollback.

## 7. Confirmación de offsets

- `enable.auto.commit=false`. El commit es **síncrono y por registro** (`commitSync({tp: offset+1})`), y se hace **después** de que el handler devuelve, es decir, después del commit de PostgreSQL.
- Dentro de una partición el procesamiento es secuencial. Si un registro falla, la librería hace `seek` a ese offset y pausa **solo esa partición**. Los registros posteriores no se procesan ni se confirman: no se puede confirmar un offset por encima de uno pendiente. Las demás particiones siguen.
- **Si el proceso cae** entre el commit de PostgreSQL y el del offset, el registro se vuelve a entregar y el Inbox responde `DUPLICATE` (TC-04).
- **Si falla el `commitSync`:**
  - si la partición fue revocada, otro miembro la recibirá y el Inbox deduplicará;
  - si no, se reintenta el registro.
- **Rebalances:** al revocar o perder particiones se limpia el estado de backoff. El nuevo propietario empieza en el último offset confirmado.
- **Parada ordenada:** `SmartLifecycle.stop()` cierra la suscripción. El registro en curso termina, se confirma su offset y el consumidor se cierra con `close-timeout`, antes de que se destruya el `DataSource`. Lo pendiente queda sin confirmar y se procesará tras el reinicio (TC-06).

## 8. Clasificación de errores, reintentos y cuarentena

| Situación | Clasificación | Acción | ¿Offset? |
|---|---|---|---|
| Evento válido nuevo | — | Inbox `PROCESSED` + Notification (+ Payload) | Sí, después del commit |
| Mismo `eventId`, misma huella | Duplicado | Sin cambios, `DUPLICATE` | Sí |
| Mismo `eventId`, otra huella | Conflicto | Original intacto. `rejected_kafka_messages` con `EVENT_ID_CONFLICT`, log ERROR (solo eventId y coordenadas) | Sí, tras el registro durable |
| Inválido, identificable (eventId, tipo y versión legibles) | Permanente | Inbox `REJECTED` con código, más cuarentena | Sí, tras el registro durable |
| Inválido, no identificable (JSON roto, sin eventId, tipo o versión no soportados) | Permanente | Solo cuarentena | Sí, tras el registro durable |
| `DataIntegrityViolationException` | Permanente (determinista) | Cuarentena `PERSISTENCE_REJECTED` | Sí |
| PostgreSQL caído, timeout, deadlock, pool agotado, cualquier otra excepción | **Transitorio** | Se propaga: la partición se pausa y se reintenta | **No** |
| Fallo al escribir la cuarentena | Transitorio | Se propaga | **No** |

- **Backoff:** `min(max-backoff, initial-backoff × 2^(n−1))` con *equal jitter*: un valor aleatorio entre la mitad y el total. Por defecto va de 1 s a 30 s.
- **Reintentos sin límite:** un error transitorio **nunca** descarta el mensaje. Al llegar a `max-immediate-attempts` (3) se registra un SEVERE y después uno cada 10 intentos; la partición queda en reintento acotado por el backoff.
- **Sin bloqueo del grupo:** mientras está pausada, el consumidor sigue llamando a `poll` (no excede `max.poll.interval.ms`) y no bloquea las demás particiones.
- **Validación de la configuración:** `max-backoff × 2 < max-poll-interval`.
- **Sin DLT:** no hay *Dead Letter Topic* y la cuarentena **no guarda el payload**. Solo guarda coordenadas, `eventId` si es legible, código, huellas y tamaño. El mensaje original se puede recuperar del topic mientras su retención lo permita, a partir de sus coordenadas.

## 9. Eventos expirados

Si `now >= expiresAt` al procesar:
- se crea una `Notification` en estado `EXPIRED` (`Notification.createExpired`, terminal, que no aparece en las consultas de pendientes);
- **no** se crea `NotificationPayload`, así que no se conserva material cifrado;
- el Inbox queda `PROCESSED` y el offset se confirma.

Un evento que llega a tiempo pero vence antes del envío lo marca `EXPIRED` el worker, que comprueba la expiración justo antes de SMTP ([notification-delivery-worker.md §10](notification-delivery-worker.md#10-expiración)).

## 9 bis. Obsolescencia de correos de invitación

El consumidor procesa dos tipos del mismo topic y la misma clave de partición: `company.invitation.created` v1 (entrega) y `company.invitation.closed` v1 (cierre: `REVOKED`, `ACCEPTED`, `DECLINED`). Cada uno tiene su handler y su fingerprint (`EventValidator.CLOSED_FINGERPRINT_LABEL`). Ambos toman `pg_advisory_xact_lock` sobre la invitación, así que dos eventos de la misma invitación nunca se deciden a la vez, ni siquiera durante un rebalanceo.

| Evento recibido | Efecto |
|---|---|
| Cierre | Inserta `invitation_closures` (definitivo, solo ids y motivo) y cancela (`INVITATION_CLOSED`) las notificaciones `PENDING` y las `PROCESSING` sin `delivery_started_at`. |
| Entrega ya vencida | Nace `EXPIRED` (sin cambios). |
| Entrega de una invitación cerrada | Nace `CANCELLED` (`INVITATION_CLOSED`) sin guardar el token cifrado. |
| Entrega con vigencia menor que otra ya registrada | Nace `CANCELLED` (`INVITATION_SUPERSEDED`) sin guardar el token. |
| Entrega con la vigencia mayor | Se crea `PENDING` y cancela (`INVITATION_SUPERSEDED`) las anteriores aún no iniciadas. |

**Carrera con el worker.** Cancelar exige `delivery_started_at IS NULL`, y `markDeliveryStarted` exige que la reclamación siga vigente. PostgreSQL serializa ambas actualizaciones sobre la fila, así que exactamente una gana:

- Si gana la cancelación, el worker descarta la reclamación sin hablar con SMTP.
- Si gana el worker, el correo sigue su curso. Un envío SMTP no se puede deshacer, pero el enlace ya no sirve en Company Service.

Lo prueba `InvitationObsolescenceIntegrationTest` (10 repeticiones concurrentes).

No hay acceso a la base de Company Service ni llamadas síncronas. Las filas de `invitation_closures` son pequeñas y no contienen datos personales; su retención sigue la de `notifications`.

## 10. `NotificationPayload` y protección del token

| Columna | Contenido |
|---|---|
| `template_data` | `invitationId`, `companyId`, `companyName`, `recipientEmail`, `role` y `expiresAt`. **Sin** `invitedBy` ni datos que la plantilla no necesita. |
| `protected_data` | `{"format":"company-invitation-token.v1", "token":{algorithm,keyId,nonce,ciphertext}, "aad":{version:"v1",eventId,invitationId,companyId,recipientEmail,eventType,eventVersion,role,expiresAt}}` |

- El token cifrado se copia **sin modificar**: no se cambian valores autenticados, no hay nonce nuevo ni se vuelve a cifrar.
- El bloque `aad` contiene exactamente los valores que forman el AAD v1 de `InvitationEncryptionContext`. El worker lo reconstruye sin el evento original. Una prueba descifra con la clave **de prueba** para demostrar que el material se conserva íntegro. El consumidor no usa claves; `NotificationSecretResolver` descifra más tarde, fuera del consumo (ver [notification-invitation-decryption.md](notification-invitation-decryption.md)).
- No se guarda el token en claro, su hash, claves ni enlaces de invitación.
- `clearProtectedData()` permitirá borrar el material cuando la entrega termine.
- `toString()` de las entidades no incluye contenido.

## 11. Consumer group y configuración

Propiedades en `notification.kafka.*` (`config-data/notification-service.yml`):

| Propiedad | Por defecto | Variable |
|---|---|---|
| `bootstrap-servers` | `localhost:9092` (Docker: `kafka:19092`) | `KAFKA_BOOTSTRAP_SERVERS` |
| `client-id` | `notification-service` | `NOTIFICATION_KAFKA_CLIENT_ID` |
| `consumer.enabled` | `true` | `NOTIFICATION_KAFKA_ENABLED` |
| `consumer.group-id` | `sanigest-notification-service-v1` | `NOTIFICATION_KAFKA_GROUP_ID` |
| `consumer.invitation-topic` | `company.invitation.delivery.v1` | `COMPANY_INVITATION_DELIVERY_TOPIC` |
| `consumer.auto-offset-reset` | `earliest` (un grupo nuevo procesa lo retenido) | `NOTIFICATION_KAFKA_AUTO_OFFSET_RESET` |
| `consumer.max-poll-records` | `20` | `NOTIFICATION_KAFKA_MAX_POLL_RECORDS` |
| `consumer.poll-timeout`, `max-poll-interval`, `session-timeout`, `default-api-timeout`, `close-timeout` | 500 ms, 5 min, 45 s, 15 s, 15 s | — |
| `consumer.max-message-bytes` | `16384` | — |
| `retry.max-immediate-attempts`, `initial-backoff`, `max-backoff` | 3, 1 s, 30 s | `NOTIFICATION_KAFKA_*` |
| `properties.*` | vacío. Para TLS y SASL en producción. | — |

- **Valores que no se pueden sustituir:** `enable.auto.commit=false`, `allow.auto.create.topics=false` y los deserializadores `String` son fijos. `properties` no puede redefinir `bootstrap.servers`, `group.id`, `client.id`, los timeouts ni los deserializadores.
- **`toString()`** no muestra los valores de `properties`, que pueden contener credenciales.
- **Conexión de la base:** `connection-timeout` de 5 s y `socketTimeout` de 30 s, para que una base caída produzca un fallo transitorio y no un hilo colgado. `logServerErrorDetail=false` evita que los mensajes de error de PostgreSQL, que Hibernate registra, incluyan valores como el destinatario.
- **Arranque sin Kafka:** el servicio arranca aunque Kafka no esté disponible. El consumidor se crea en su propio hilo y reintenta con backoff. La liveness no depende de Kafka.

**Monitorizar el lag:**

```bash
docker compose exec kafka /opt/kafka/bin/kafka-consumer-groups.sh \
  --bootstrap-server kafka:19092 --describe --group sanigest-notification-service-v1
```

**Métricas** (Micrometer, sin `eventId`, `notificationId`, `invitationId`, `companyId` ni correo como etiquetas):
- `sanigest.inbox.events.received`, `processed`, `duplicate`, `conflict`;
- `sanigest.inbox.events.rejected{reason}`, donde la razón es el código sin la ruta;
- `sanigest.inbox.processing.failure{exception}`;
- `sanigest.inbox.processing.duration{result}`;
- `sanigest.notification.created`, `sanigest.notification.expired`.

**Logs:** solo `eventId`, topic, partición, offset, resultado, códigos y el nombre simple de la excepción. Nunca payload, correo, token, ciphertext, nonce ni mensajes completos de excepción. Hay pruebas que lo verifican, incluida la E2E, que inspecciona los logs del contenedor.

## 12. Secuencias

**Procesamiento y reentrega tras una caída antes del commit del offset:**

```
Kafka        Subscription        Consumer        InboxEventService            PostgreSQL
  │ registro(o=7) │                  │                    │                          │
  │──────────────►│ onRecord ───────►│ validate           │                          │
  │               │                  │ process ──────────►│ BEGIN                    │
  │               │                  │                    │ INSERT inbox ON CONFLICT ►│ 1 fila
  │               │                  │                    │ INSERT notification ─────►│
  │               │                  │                    │ INSERT payload ──────────►│
  │               │                  │                    │ UPDATE inbox PROCESSED ──►│
  │               │                  │◄──── PROCESSED ────│ COMMIT ──────────────────►│
  │               │◄─── devuelve ────│                    │                          │
  │◄─ commitSync(8)                  │                    │                          │
  ╳ (si el proceso cae aquí, antes de commitSync)
  │ registro(o=7) │ (reentrega)      │ process ──────────►│ INSERT … ON CONFLICT ────►│ 0 filas
  │               │                  │                    │ SELECT (misma huella)    │
  │◄─ commitSync(8) ◄────────────────│◄──── DUPLICATE ────│ COMMIT                   │
```

**Error transitorio:**

```
Consumer ── process ──► PostgreSQL no responde (timeout) ──► rollback ──► excepción
Subscription: seek(7) · pause(partición) · resumeAt = ahora + backoff(n) · sin commit
… poll sigue (otras particiones avanzan) … resume → reintento → PROCESSED → commitSync(8)
```

## 13. Limitaciones: entrega SMTP futura

- Inbox protege los efectos en Notification DB, **no** el envío. El futuro worker deberá:
  - reclamar con `FOR UPDATE SKIP LOCKED` y `claim_id`;
  - enviar sin transacción abierta;
  - cerrar con `UPDATE … WHERE claim_id`;
  - volver a comprobar `expiresAt`.
- Si el worker cae entre el envío SMTP y el registro de `SENT`, el correo puede repetirse. SMTP no tiene idempotencia; como mucho se puede usar un `Message-ID` estable.
- El descifrado ya existe (`NotificationSecretResolver`, solo en memoria, clave por `keyId`); el worker deberá usarlo tras reclamar la notificación y llamar después a `clearProtectedData`. Ver [notification-invitation-decryption.md](notification-invitation-decryption.md).

## 14. Seguridad antes de producción

- Kafka con TLS y SASL (`notification.kafka.properties.*` desde secretos), con ACL de **solo lectura** sobre el topic y el grupo para este servicio.
- Retención del topic coherente con la expiración de las invitaciones y con la recuperación desde cuarentena. El ciphertext permanece en el topic durante la retención.
- Política de retención y purga para `inbox_events` y `rejected_kafka_messages`, sin purgar `inbox_events` más rápido de lo que dura la retención del topic, porque se perdería la deduplicación.
- Procedimiento operativo para revisar la cuarentena y los conflictos.
- Alertas: `sanigest.inbox.events.conflict > 0`, fallos sostenidos, lag del grupo.
- Migraciones versionadas (hoy, `ddl-auto: update` más scripts idempotentes).
- Gestión de claves para el worker en un KMS o Vault. La rotación por `keyId` con claves locales ya está implementada ([notification-invitation-decryption.md §6-7](notification-invitation-decryption.md#6-rotación-de-claves)).

## 15. Pruebas

| Clase | Tipo | Cobertura |
|---|---|---|
| `EventValidatorTest` (33) | Unitaria | Contrato, límites, claves duplicadas, tipos, Base64 canónico, OWNER, huella estable ante orden/espacios/escapes y sensible al contenido. |
| `InboxEventServiceTest` (16) | Unitaria (mocks) | PROCESSED, DUPLICATE, CONFLICT, REJECTED, RECEIVED inconsistente, handlers duplicados, sin handler. |
| `CompanyInvitationKafkaConsumerTest` (15) | Unitaria + `MockConsumer` real de la librería | Contrato devolver/lanzar, cuarentena durable antes del offset, fallo de cuarentena sin commit, metadatos, logs sin datos sensibles, commit solo después de la transacción, sin offset posterior a uno pendiente, ciclo de vida. |
| `KafkaRecordSubscriptionTest` (11) | Unitaria (kafka-messaging) | Commit tras éxito, reintento, aislamiento entre particiones, fallo de commit, cierre ordenado, backoff. |
| `InboxPostgresIntegrationTest` (11) | PostgreSQL 17 | TC-01 a TC-09 de §38, incluidas la carrera de 8 transacciones, la transacción retenida (commit y rollback), los rollbacks inyectados y las restricciones físicas. |
| `InboxKafkaIntegrationTest` (7) | Kafka 4.1.1 + PostgreSQL 17 | TC-01 a TC-07 de §39: consumo real, duplicados, PostgreSQL pausado con `docker pause`, caída tras el commit de BD, mensajes inválidos sin bloquear la partición, reinicio y dos instancias del mismo grupo. |
| `CompanyToNotificationE2ETest` (1, en company-service) | Company (JVM) + Kafka + imagen Docker de Notification | TC-08: invitación por el caso de uso interno, Outbox `PUBLISHED`, Inbox `PROCESSED`, Notification `PENDING`, material protegido íntegro, sin membresías ni correos, logs limpios. Se activa con `-Dsanigest.e2e.notification-image=<imagen>`. |
