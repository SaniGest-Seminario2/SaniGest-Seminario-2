# Notification Service: `NotificationDeliveryWorker` (entrega de correos)

> **Estado:** implementado. El worker toma las notificaciones `PENDING` que registra el Inbox, recupera el token
> cifrado, renderiza el correo y lo entrega con `SmtpEmailSender`, **solo** a un servidor de captura local (Mailpit,
> modo `CAPTURE`). Ningún correo sale a Internet. No hay endpoints de aceptación, reenvío ni revocación.

Relacionados: [notification-service.md](notification-service.md) (modelo de datos),
[notification-inbox.md](notification-inbox.md) (consumo idempotente),
[notification-invitation-decryption.md](notification-invitation-decryption.md) (descifrado),
[notification-email-rendering.md](notification-email-rendering.md) (plantillas),
[notification-email-delivery.md](notification-email-delivery.md) (`EmailSender`, Mailpit, clasificación SMTP).

## Qué significa cada estado (leer primero)

| Afirmación | Correcto |
|---|---|
| `OutboxEvent PUBLISHED` | Kafka confirmó el evento. **No** significa que se haya enviado un correo. |
| `InboxEvent PROCESSED` | Notification Service registró la notificación (y su material cifrado). **No** significa que se haya enviado un correo. |
| `Notification SENT` | El servidor SMTP **aceptó** el mensaje. En desarrollo: Mailpit lo capturó. No implica entrega en un buzón, lectura ni apertura. |
| `Notification DELIVERY_UNKNOWN` | No se sabe si el servidor SMTP aceptó el mensaje (corte después de iniciar la transmisión). **No** es un fallo: el correo pudo llegar. No se reintenta automáticamente. |
| `SENT` ≠ invitación aceptada | La `CompanyInvitation` sigue `PENDING` en Company Service; Notification Service nunca la modifica ni crea membresías o usuarios. |
| Inbox ≠ exactly-once SMTP | El Inbox garantiza una notificación por evento. El envío SMTP es *at-most-once* por defecto (ambigüedad ⇒ `DELIVERY_UNKNOWN`), pero ningún sistema puede garantizar *exactly-once* frente a un servidor SMTP. |

Identificadores: `eventId` (evento Kafka, = `source_event_id`), `notificationId` (fila `notifications`), `claimId`
(fencing token, nuevo en cada reclamación), `smtpMessageId` (cabecera `Message-ID` aceptada por SMTP),
`invitationId` (`reference_id`, la invitación en Company Service).

## 1. Arquitectura

El Inbox y el worker están separados: el consumidor Kafka solo persiste (sin SMTP, sin claves) y confirma el offset;
el worker trabaja después, por polling sobre PostgreSQL. Con Mailpit caído Kafka e Inbox siguen funcionando.

```
 Company Service                        Notification Service
┌───────────────────┐   Kafka   ┌──────────────────────────────────────────────────────────────────┐
│ CompanyInvitation │  topic    │ KafkaListener ─► InboxEventService ─► notifications (PENDING)     │
│ + OutboxEvent     ├──────────►│                                       notification_payloads       │
│ OutboxPublisher   │           │                                         (protected_data cifrado)  │
└───────────────────┘           │                                                                    │
                                │ NotificationDeliveryScheduler (@Scheduled fixedDelay)              │
                                │   └► NotificationDeliveryWorker (pool acotado, semáforo)           │
                                │        ├ NotificationClaimService   (tx corta: recover + claim)    │
                                │        ├ NotificationDeliveryDataLoader (tx lectura)               │
                                │        ├ NotificationRendererRegistry                              │
                                │        │   └ CompanyInvitationEmailRenderer                        │
                                │        │       └ NotificationSecretResolver (descifra en memoria)  │
                                │        ├ NotificationDeliveryStateService (tx cortas, fencing)     │
                                │        ├ NotificationRetryPolicy (backoff + jitter)                │
                                │        └ EmailSender = SmtpEmailSender ─────SMTP────► Mailpit      │
                                │ NotificationPayloadCleanupScheduler (borra secretos retirados)     │
                                └──────────────────────────────────────────────────────────────────┘
```

Clases nuevas (paquete `delivery` salvo indicación): `NotificationDeliveryWorker`, `NotificationDeliveryScheduler`,
`NotificationClaimService`, `NotificationDeliveryStateService`, `NotificationRetryPolicy`,
`NotificationDeliveryMetrics`, `ClaimedNotification`, `DeliveryLogThrottle`, `NotificationPayloadCleanupService`,
`NotificationPayloadCleanupScheduler`; `config/NotificationDeliveryProperties`,
`config/NotificationDeliveryConfiguration`; `repository/NotificationRepositoryCustom(+Impl)`,
`repository/NotificationPayloadRepositoryCustom(+Impl)` (SQL nativo con `JdbcClient`).

No se añadió dependencia Maven hacia Company Service. Los patrones del Outbox (claim, lease, fencing, backoff) se
replicaron en lugar de extraerse a una librería: son ~40 líneas con semánticas distintas (publicación idempotente
frente a SMTP no idempotente) y compartirlos acoplaría dos servicios.

### Secuencia de una entrega

```
Scheduler   Worker            ClaimService/DB        Loader/Renderer      StateService/DB      SmtpEmailSender  Mailpit
   │ tick     │                     │                       │                    │                    │            │
   ├─────────►│ recoverAbandoned ──►│ (tx) leases vencidos  │                    │                    │            │
   │          │ claim(libres) ─────►│ (tx) UPDATE…SKIP LOCKED, claim_id nuevo, attempts+1               │            │
   │          │◄─ ClaimedNotification(id, claimId, lockedUntil, expiresAt)       │                    │            │
   │          │ ¿expirada? ─────────────────────────────────────────────────────►│ markExpired+limpia │            │
   │          │ load(id) ──────────────────────────────►│ (tx lectura)          │                    │            │
   │          │ validar status=PROCESSING y claimId     │                       │                    │            │
   │          │ render(data, claimId) ─────────────────►│ descifra + Thymeleaf  │                    │            │
   │          │ ¿expirada? / markDeliveryStarted ──────────────────────────────►│ (tx) delivery_started_at        │
   │          │ send(RenderedEmail) ──────────────────────────────────────────────────────────────►│ SMTP ─────►│
   │          │◄──────────────────────────────────────────────── EmailDeliveryResult(messageId) ───┤◄── 250 ───┤
   │          │ markSent(claimId, messageId) ──────────────────────────────────►│ (tx) SENT + borra protected_data│
```

Ninguna transacción de base de datos está abierta durante el descifrado, el renderizado o la conversación SMTP.

## 2. Estados

```
            Inbox
              │
              ▼
          PENDING ◄─────────── retry (backoff) ─────────────┐
              │ claim (SKIP LOCKED, claimId, attempts+1)     │
              ▼                                              │
         PROCESSING ──── error antes de enviar ──────────────┤
              │   └─ lease vencido sin delivery_started_at ──┘ (se vuelve a reclamar)
              │ markDeliveryStarted
              ▼
   PROCESSING (delivery_started_at)
      │            │                 │                       │
  SMTP acepta   error seguro      corte ambiguo /         lease vencido
      │         (conexión, 4xx)   lease vencido           tras iniciar
      ▼            ▼                 ▼                       ▼
     SENT       PENDING        DELIVERY_UNKNOWN        DELIVERY_UNKNOWN
  (borra       (retry)
   secreto)
  Otros finales: FAILED (permanente o intentos agotados), EXPIRED (vence antes de entregarse, borra secreto),
  CANCELLED (reservado, no usado por el worker).
```

`DELIVERY_UNKNOWN` es terminal (`isTerminal()`); con `retry-ambiguous-delivery: true` la recuperación lo devolvería a
`PENDING` en lugar de marcarlo, aceptando el riesgo de un correo duplicado.

## 3. Reclamación con `FOR UPDATE SKIP LOCKED`

`NotificationRepositoryCustomImpl.claim` es una sola sentencia (CTE `SELECT … FOR UPDATE SKIP LOCKED` +
`UPDATE … RETURNING`). Candidatas:

- `PENDING` con `next_attempt_at <= now`, o `PROCESSING` con lease vencido **y** `delivery_started_at IS NULL`
  (abandonada antes de enviar: es seguro reintentar);
- `attempts < max-attempts` y `expires_at` nulo o futuro;
- orden `next_attempt_at, created_at, id`; `LIMIT` = capacidad libre del worker (nunca más que eso).

La reclamación fija `status = PROCESSING`, `locked_by` (host-pid-aleatorio), `locked_until = now + lease`,
`claim_id = gen_random_uuid()`, `attempts = attempts + 1` (cuenta reclamaciones, no conexiones), `version + 1`.
Varias instancias reclaman en paralelo sin bloquearse ni repartir la misma fila.

## 4. Lease, `claimId` y fencing

Cada transición posterior es un `UPDATE … WHERE id = :id AND status = 'PROCESSING' AND claim_id = :claimId`. Si un
worker lento pierde su lease y otro reclama la fila, el `claimId` ya no coincide y la actualización afecta 0 filas:
el resultado se descarta (`stale`), sin pisar el trabajo del otro. El `claimId` se pasa también al renderer
(`NotificationSecretResolver` comprueba que el material pertenece a la reclamación vigente).

`lease-duration` (2 min) debe ser ≥ 2 × (connectiontimeout + timeout + writetimeout de SMTP); se valida al arrancar.
`shutdown-timeout` debe ser menor que el lease.

## 5. Registro de inicio de entrega

Antes de abrir SMTP, `markDeliveryStarted` guarda `delivery_started_at` en su propia transacción (exige lease
vigente, no iniciado y no expirado). Es la frontera de seguridad:

- sin `delivery_started_at`: nada se transmitió; un fallo o un lease vencido permite reintentar;
- con `delivery_started_at`: el correo pudo llegar; un resultado incierto o un lease vencido ⇒ `DELIVERY_UNKNOWN`.

Si no se puede registrar el inicio (BD caída), no se envía y se reintenta (`DELIVERY_START_NOT_RECORDED`).

## 6. Recuperación tras reinicio (escenarios)

`NotificationClaimService.recoverAbandoned()` se ejecuta en cada ciclo, antes de reclamar:

| Escenario | Situación | Resultado |
|---|---|---|
| A | Caída antes de `delivery_started_at`, invitación vigente | La claim query la vuelve a reclamar (`lease.expired{outcome=RECLAIMED}`). |
| B | Caída después de `delivery_started_at` | `DELIVERY_UNKNOWN` con `LEASE_EXPIRED_AFTER_DELIVERY_START` (sin reenvío). |
| C | Lease vencido y la invitación ya expiró sin entregarse | `EXPIRED` + borrado del secreto. |
| D | Lease vencido con intentos agotados, sin iniciar | `FAILED` (`LEASE_EXPIRED_MAX_ATTEMPTS`). |
| E | SMTP aceptó pero no se pudo registrar `SENT` | El lease vence ⇒ `DELIVERY_UNKNOWN`; si luego llega el `markSent` tardío, `recordLateAcceptance` guarda el `smtp_message_id` y `LATE_SMTP_ACCEPTANCE`. |

## 7. Concurrencia

`ThreadPoolExecutor` de `max-concurrency` hilos (`notification-delivery-N`) con cola acotada y un `Semaphore`: el
ciclo reclama como máximo `min(batch-size, permisos libres)`; si no hay permisos no consulta la base. Nunca se
acumulan notificaciones reclamadas esperando un hilo (lo que haría vencer sus leases).

## 8. Reintentos, backoff y jitter

`NotificationRetryPolicy` (5 intentos, 5 s inicial, 5 min máximo, *equal jitter*: espera aleatoria en
`[base/2, base]`, `base = min(initial × 2^(n-1), max)`, sin desbordamiento).

| Clasificación | Ejemplos | Decisión |
|---|---|---|
| RETRYABLE | `MAIL_CONNECTION_FAILED`, `MAIL_TIMEOUT` antes de transmitir, 4xx, descifrado transitorio | `PENDING` con backoff; al agotar intentos `FAILED` (`MAX_ATTEMPTS_EXCEEDED`). Si el siguiente intento caería después de `expiresAt` ⇒ `EXPIRED`. |
| PERMANENT | 5xx de destinatario, `INVALID_MAIL_CONFIGURATION`, autenticación, plantilla inválida, `INVITATION_DECRYPTION_FAILED:*` permanente | `FAILED`. |
| AMBIGUOUS | `MAIL_DELIVERY_UNKNOWN`, error inesperado después de iniciar | `DELIVERY_UNKNOWN`. |
| EXPIRED | `now >= expiresAt` | `EXPIRED` + borrado del secreto. |
| CONFIGURATION | Correo deshabilitado en caliente | `PENDING` a `max-backoff` sin consumir el intento. |
| STALE | `claimId` ya no vigente | Se descarta el resultado. |

`last_error_code` solo guarda códigos saneados (`[A-Za-z0-9_.:]{1,100}`), nunca mensajes ni excepciones SMTP.

## 9. Resultados ambiguos y límites de SMTP

SMTP no ofrece idempotencia: si la conexión se corta tras enviar `DATA`, el servidor pudo aceptar el mensaje. Con
`retry-ambiguous-delivery: false` (por defecto, sin variable de entorno a propósito) se prefiere no duplicar
invitaciones: el estado queda `DELIVERY_UNKNOWN` para revisión. `SENT` solo indica aceptación del servidor; no hay
DSN, rebotes ni confirmación de lectura.

## 10. Expiración

Se comprueba `now >= expiresAt` en: la claim query, antes de cargar/descifrar, después de cargar, después de
renderizar y justo antes de SMTP (dentro de `markDeliveryStarted`). Además la recuperación expira leases vencidos y el
Inbox crea directamente `EXPIRED` (sin payload) los eventos que llegan vencidos. Una invitación expirada nunca se
envía.

## 11. Limpieza de secretos

- `markSent` y `markExpired` borran `protected_data` en **la misma transacción** que el cambio de estado.
- `NotificationPayloadCleanupService` (cada `cleanup-interval`, lotes de `cleanup-batch-size`,
  `FOR UPDATE SKIP LOCKED`) borra el material de notificaciones `SENT/EXPIRED/CANCELLED`, de invitaciones vencidas
  que no estén en una entrega activa y de `FAILED/DELIVERY_UNKNOWN`. Nunca borra filas de `notifications` ni
  `inbox_events`.
- `RenderedEmail`, HTML, texto, enlace y token solo existen en memoria durante el intento.

## 12. Esquema

Sin migraciones aplicadas modificadas; cambios aditivos e idempotentes en `db/notifications.sql` y `db/inbox.sql`
(Hibernate `update` añade las columnas):

- columnas `delivery_started_at`, `smtp_message_id` (≤ 255);
- `notifications_status_check` recreado con `DELIVERY_UNKNOWN`;
- `ck_notifications_delivery_started`, `ck_notifications_smtp_message_id`; `ck_notifications_claimed_attempts`
  incluye `DELIVERY_UNKNOWN`;
- índice parcial `idx_notification_payloads_protected` para la limpieza.

## 13. Configuración

`config-data/notification-service.yml`, bloque `notification.delivery`:

| Propiedad | Por defecto | Variable |
|---|---|---|
| `enabled` | `false` | `NOTIFICATION_DELIVERY_ENABLED` |
| `poll-interval` | `2s` | `NOTIFICATION_DELIVERY_POLL_INTERVAL` |
| `batch-size` | `20` | `NOTIFICATION_DELIVERY_BATCH_SIZE` |
| `max-concurrency` | `3` | `NOTIFICATION_DELIVERY_MAX_CONCURRENCY` |
| `lease-duration` | `2m` | `NOTIFICATION_DELIVERY_LEASE_DURATION` |
| `max-attempts` | `5` | `NOTIFICATION_DELIVERY_MAX_ATTEMPTS` |
| `initial-backoff` / `max-backoff` | `5s` / `5m` | `NOTIFICATION_DELIVERY_INITIAL_BACKOFF` / `_MAX_BACKOFF` |
| `retry-ambiguous-delivery` | `false` | — |
| `shutdown-timeout` | `15s` | `NOTIFICATION_DELIVERY_SHUTDOWN_TIMEOUT` |
| `cleanup-enabled` / `cleanup-interval` / `cleanup-batch-size` | `true` / `5m` / `100` | `NOTIFICATION_PAYLOAD_CLEANUP_*` |

El worker y su scheduler solo existen si `notification.delivery.enabled=true` **y** `notification.mail.enabled=true`
(`@ConditionalOnProperty`); el modo de correo debe ser `CAPTURE` con host en `allowed-smtp-hosts`
(`localhost`, `127.0.0.1`, `mailpit`). `compose.yml` lo habilita en desarrollo apuntando a `mailpit`. En
`config-data` no hay secretos.

## 14. Health, observabilidad y apagado

- Health `notificationDelivery`: `UP` si acepta trabajo, `OUT_OF_SERVICE` al apagarse. **No** está en liveness ni
  readiness: Mailpit caído no reinicia el servicio ni detiene el consumo de Kafka (solo genera reintentos).
- Métricas (`sanigest.notification.delivery.*`): `claimed`, `sent`, `stale`, `retry{reason}`, `failed{reason}`,
  `expired{source=WORKER|RECOVERY}`, `unknown{reason}`, `lease.expired{outcome}`, `duration{outcome}`, gauges
  `in_flight` y `capacity`; `sanigest.notification.payload.cleanup`. Las etiquetas son códigos acotados (se corta
  el sufijo tras `:`), nunca identificadores, correos ni secretos.
- Logs: `notificationId`, `claimId`, `attempts`, códigos. Nunca token, hash, claves, ciphertext, enlace, HTML,
  texto, MIME ni destinatario; errores repetidos se limitan con `DeliveryLogThrottle`; sin depuración de Jakarta Mail.
- Apagado (`SmartLifecycle.stop`): deja de reclamar, espera hasta `shutdown-timeout` a las entregas en curso; lo no
  terminado lo recupera el lease (escenarios A/B).

## 15. Pruebas

| Prueba | Cobertura |
|---|---|
| `NotificationRetryPolicyTest` (25) | Backoff, jitter, límites, clasificación, expiración antes del reintento. |
| `NotificationDeliveryWorkerTest` (34) | Flujo, errores en cada fase, fencing, expiración, capacidad, apagado, logs sin secretos. |
| `NotificationDeliveryConfigurationTest` (6) | Validación de propiedades y lease frente a timeouts SMTP. |
| `NotificationClaimIntegrationTest` (17, PostgreSQL 17) | TC-01..TC-12: SKIP LOCKED concurrente, leases, fencing, recuperación A–E, limpieza, restricciones. |
| `NotificationDeliveryIntegrationTest` (5, PostgreSQL + Mailpit) | Entrega automática, contenido, caída y recuperación de Mailpit (proxy TCP local), expiración durante la caída, evento duplicado. |
| `CompanyInvitationDeliveryE2ETest` (company-service) | Company → Outbox → Kafka → Inbox → Worker → Mailpit con la imagen Docker real; reentrega Kafka sin segundo correo; token del enlace = `token_hash`. Requiere `-Dsanigest.e2e.notification-image=…`. |

```bash
cd services/notification-service && mvn test
cd services/company-service && mvn test -Dtest=CompanyInvitationDeliveryE2ETest \
  -Dsanigest.e2e.notification-image=sanigest-seminario-2-notification-service:latest
```

## 16. Prueba manual en desarrollo

```bash
docker compose build notification-service       # requiere NOTIFICATION_DB_PASSWORD en .env
docker compose up -d kafka mailpit company-service notification-service
```

1. Crear una invitación con un destinatario de `example.com` por el flujo normal de Company Service.
2. Notification DB: `SELECT status, attempts, last_error_code, sent_at, smtp_message_id FROM notifications ORDER BY created_at DESC LIMIT 5;`
   → `SENT`. `SELECT count(*) FROM notification_payloads WHERE protected_data IS NOT NULL;` → no incluye esa notificación.
3. Mailpit (solo local): http://localhost:8025 — el correo aparece capturado; nada se reenvía (relay deshabilitado).
4. Caída simulada: `docker compose stop mailpit`, crear otra invitación → `PENDING` con `MAIL_CONNECTION_FAILED` y
   `attempts` creciente; `docker compose start mailpit` → `SENT`.
5. Company DB: la invitación sigue `PENDING`.

No borrar volúmenes ni bases de datos para repetir la prueba.

## 17. Pendiente antes de producción

- Proveedor SMTP real (otro modo distinto de `CAPTURE`, TLS, credenciales en un gestor de secretos) y su política
  de destinos.
- Herramienta operativa para revisar `DELIVERY_UNKNOWN` y `FAILED` (reenvío manual explícito).
- Rebotes/DSN y supresión de destinatarios; límites de envío por proveedor.
- Alertas sobre `retry`, `failed`, `unknown` y `lease.expired`.
- Endpoints de aceptación, reenvío y revocación de invitaciones (fuera de alcance).
