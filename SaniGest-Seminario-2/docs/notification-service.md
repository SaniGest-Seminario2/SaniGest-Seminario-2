# Notification Service

Notification Service gestiona el ciclo de vida de la **entrega** de notificaciones generadas por los dominios de SaniGest. La primera integración prevista es el correo de invitación a una empresa. Más adelante podrá cubrir facturas, pagos, cuentas por cobrar y por pagar, recordatorios, alertas de inventario, reportes y comunicaciones administrativas.

> **Estado actual: consumo idempotente, persistencia, preparación y entrega automática de correos (solo Mailpit).**
> - El servicio consume `company.invitation.delivery.v1` con Inbox Pattern ([notification-inbox.md](notification-inbox.md)).
> - Valida cada evento y registra en una sola transacción el `InboxEvent`, la `Notification` (`PENDING`, o `EXPIRED` si ya venció) y su `NotificationPayload` con el token **todavía cifrado**.
> - Puede descifrar tokens de invitación solo en memoria y para uso interno ([notification-invitation-decryption.md](notification-invitation-decryption.md)); el consumidor Kafka no descifra.
> - Puede **preparar** el correo de invitación (enlace seguro, plantillas HTML y texto, `RenderedEmail`) para uso interno ([notification-email-rendering.md](notification-email-rendering.md)).
> - Tiene `EmailSender`/`SmtpEmailSender` para entregar un `RenderedEmail` por SMTP, **solo** a un servidor de captura local (Mailpit, modo `CAPTURE`) ([notification-email-delivery.md](notification-email-delivery.md)). Lo invoca el `NotificationDeliveryWorker` ([notification-delivery-worker.md](notification-delivery-worker.md)). `PROCESSED` en el Inbox no significa que se haya enviado nada; `SENT` significa que el SMTP (Mailpit) aceptó el mensaje.

## Responsabilidades y límites

| Notification Service sí | Notification Service no |
|---|---|
| Recibir solicitudes de notificación mediante eventos (Kafka + Inbox Pattern). | Autenticar usuarios, registrarlos ni administrar credenciales. |
| Registrar notificaciones y sus estados de entrega. | Verificar correos ni restablecer contraseñas: lo hace Keycloak. |
| Preparar contenido a partir de plantillas (invitaciones; [detalle](notification-email-rendering.md)). | Crear empresas o membresías, ni validar permisos empresariales. |
| Gestionar intentos y errores de entrega (pendiente). | Crear, aceptar, revocar ni modificar invitaciones. |
| Integrarse con proveedores de correo (pendiente). | Administrar roles empresariales. |
| Proporcionar trazabilidad técnica y procesar de forma idempotente (Inbox Pattern). | Ser fuente de verdad de ningún recurso de negocio. |

Company Service sigue siendo la fuente de verdad de las invitaciones. Notification Service solo gestiona su **entrega**. Una invitación puede seguir `PENDING` en Company Service aunque su correo esté `SENT`.

## Arquitectura

```
                    ┌─────────────── Company Service ───────────────┐
                    │ CompanyInvitationService ─► outbox_events      │
                    │ OutboxPublisher ─► kafka-messaging (acks=all)  │
                    └───────────────────────┬───────────────────────┘
                                            │ company.invitation.delivery.v1
                                            ▼  (at-least-once, clave = invitationId)
                                   ┌─────────────────┐
                                   │      Kafka      │
                                   └────────┬────────┘
                                            │  grupo sanigest-notification-service-v1
┌──────────────────────── Notification Service ┼────────────────────────────────┐
│                                              ▼                                 │
│  kafka-messaging subscribeRecords ─► CompanyInvitationKafkaConsumer            │
│    ─► EventValidator ─► InboxEventService (1 transacción):                     │
│         inbox_events + notifications + notification_payloads ─► commit ─► offset│
│    inválidos ─► rejected_kafka_messages (sin payload)                          │
│  Loader ─► RendererRegistry ─► CompanyInvitationEmailRenderer ─► RenderedEmail │
│  [pendiente] worker de entrega (leases + claimId) ─► EmailSender (Smtp…) ─► SMTP│
│                                                                                │
│  MailConfiguration (valida SMTP y modo CAPTURE, no conecta) · Security · Actuator│
└──────┬───────────────────────────────┬─────────────────────────┬──────────────┘
       │ JDBC                          │ registro                 ┊ SMTP (sin llamador aún)
       ▼                               ▼                          ▼
 notification-db (PostgreSQL 17)   Eureka              Mailpit (dev) / proveedor (prod)
 sanigest_notification             Config Server ◄─ configuración al arrancar
```

- **Database per Service:** `notification-db` es una instancia PostgreSQL exclusiva. No se accede a Company DB, User DB ni Keycloak DB, y no hay claves foráneas ni relaciones JPA hacia otros servicios.
- **Sin dependencias Maven** hacia Company Service ni User Service. Librerías internas usadas:
  - `validation` (`@ValidEmail`);
  - `kafka-messaging` (`subscribeRecords`);
  - `company-event-contract`, el contrato compartido, sin un contrato paralelo.

  `security`, `errors` y `grpc-communication` se incorporarán cuando exista una necesidad real.

## Estructura

```
services/notification-service/
├── Dockerfile
├── pom.xml
└── src/
    ├── main/java/com/sanigest/notification/
    │   ├── NotificationServiceApplication.java
    │   ├── config/      ClockConfig, MailConfiguration, NotificationMailProperties, SecurityConfig,
    │   │                KafkaConsumerConfiguration, NotificationKafkaProperties, InvitationDecryption*,
    │   │                FrontendProperties, NotificationTemplateProperties, NotificationTemplateConfiguration
    │   ├── entity/      Notification, NotificationPayload, RecipientPolicy
    │   ├── enums/       NotificationChannel, NotificationStatus, NotificationType
    │   ├── events/      EventValidator, ValidatedEvent, InvalidEventException, IncomingEventHandler,
    │   │                CompanyInvitationEventHandler
    │   ├── inbox/       InboxEvent, InboxEventRepository(+Custom/Impl), InboxEventService, InboxMetrics,
    │   │                InboxStatus, InboxProcessingResult, UnsupportedEventException
    │   ├── messaging/   CompanyInvitationKafkaConsumer, KafkaRecordMetadata, RejectedKafkaMessage(+Repository),
    │   │                RejectedMessageService
    │   ├── links/       InvitationLinkBuilder, SensitiveInvitationLink
    │   ├── rendering/   NotificationDeliveryData(+Loader), NotificationRenderer(+Registry), RenderedEmail,
    │   │                EmailSubjectPolicy, RenderingFailure, NotificationRenderingException, RenderingMetrics
    │   ├── repository/  NotificationRepository, NotificationPayloadRepository
    │   ├── security/    EventFingerprint, NotificationSecretResolver, InvitationTokenDecryptionService, …
    │   └── templates/   TemplateIdentifier, NotificationTemplateCatalog, NotificationTemplateEngine,
    │                    CompanyInvitationEmailRenderer, CompanyInvitationTemplateData, CompanyInvitationLocalization
    ├── main/resources/  application.yml, db/notifications.sql, db/inbox.sql,
    │                    templates/notifications/company-invitation/v1/es/email.{html,txt}
    └── test/            unitarias, integración PostgreSQL y Kafka (ver "Pruebas"), application.yml
```

No se crean paquetes `dtos` ni controladores: no hay endpoints de negocio.

## Modelo `Notification` (tabla `notifications`)

| Campo | Columna | Tipo | Reglas |
|---|---|---|---|
| `id` | `id` | `uuid` PK | Identificador de la **entrega**. Lo genera la entidad. |
| `sourceEventId` | `source_event_id` | `uuid` NOT NULL | `eventId` del evento Kafka de origen. Nunca es la PK. |
| `sourceService` | `source_service` | `varchar(100)` NOT NULL | Kebab-case, p. ej. `company-service`. |
| `correlationId` | `correlation_id` | `varchar(100)` | Opcional. Identificador técnico sin espacios. |
| `companyId` | `company_id` | `bigint` | Referencia lógica a Company Service (> 0). Obligatoria según el tipo. |
| `referenceId` | `reference_id` | `varchar(100)` | Agregado de origen (p. ej. `invitationId`). Obligatoria según el tipo. |
| `type` | `type` | `varchar(50)` NOT NULL | `NotificationType`, `EnumType.STRING`. |
| `channel` | `channel` | `varchar(20)` NOT NULL | `NotificationChannel`, `EnumType.STRING`. |
| `recipient` | `recipient` | `varchar(254)` NOT NULL | EMAIL: normalizado (strip + minúsculas) y validado con `@ValidEmail`. |
| `templateKey` | `template_key` | `varchar(100)` NOT NULL | Por ejemplo `company-invitation`. |
| `templateVersion` | `template_version` | `integer` NOT NULL | > 0. |
| `status` | `status` | `varchar(20)` NOT NULL | `NotificationStatus`. Inicial: `PENDING`. |
| `attempts` | `attempts` | `integer` NOT NULL | ≥ 0. Inicial: 0. |
| `nextAttemptAt` | `next_attempt_at` | `timestamptz` NOT NULL | Inicial: `createdAt`. |
| `expiresAt` | `expires_at` | `timestamptz` | > `createdAt`. Obligatoria según el tipo. |
| `createdAt` / `updatedAt` | `created_at` / `updated_at` | `timestamptz` NOT NULL | `updatedAt ≥ createdAt`. |
| `sentAt` | `sent_at` | `timestamptz` | Informada si y solo si `SENT`. |
| `lastErrorCode` | `last_error_code` | `varchar(100)` | Código técnico, nunca un mensaje de excepción ni datos personales. |
| `lockedBy` / `lockedUntil` / `claimId` | `locked_by` / `locked_until` / `claim_id` | | Lease y fencing token del worker. Informados si y solo si `PROCESSING`. |
| `deliveryStartedAt` | `delivery_started_at` | | Instante en que el worker inició la transmisión SMTP (registrado antes de abrirla). |
| `smtpMessageId` | `smtp_message_id` | 255 | `Message-ID` aceptado por SMTP (`SENT`, o `DELIVERY_UNKNOWN` con aceptación tardía). |
| `version` | `version` | `bigint` NOT NULL | `@Version` (optimistic locking). |

Todas las fechas son `Instant` en UTC truncados a microsegundos (la precisión de PostgreSQL). El reloj se inyecta como `Clock` (`ClockConfig`).

### Diagrama entidad-relación

```
┌──────────────────────────── notifications ────────────────────────────┐
│ PK  id                uuid                                             │
│     source_event_id   uuid        NOT NULL ┐                           │
│     type              varchar(50) NOT NULL │ UNIQUE                    │
│     channel           varchar(20) NOT NULL │ uk_notifications_         │
│     recipient         varchar(254)NOT NULL ┘ source_delivery           │
│     source_service, correlation_id, template_key, template_version     │
│     company_id   ┄┄┄┄► (referencia lógica a Company Service, sin FK)   │
│     reference_id ┄┄┄┄► (p. ej. invitationId, sin FK)                   │
│     status, attempts, next_attempt_at, expires_at, sent_at,            │
│     last_error_code, locked_by, locked_until, claim_id,                │
│     created_at, updated_at, version                                    │
└────────────────────────────────────────────────────────────────────────┘
```

Las tablas `inbox_events`, `notification_payloads` (1 ─ 0..1 con `notifications`, FK `ON DELETE CASCADE`) y `rejected_kafka_messages` se describen en [notification-inbox.md](notification-inbox.md#5-modelo-de-datos-dbinboxsql). Una notificación `EXPIRED` puede tener `expires_at <= created_at` (invitación recibida ya vencida).

### Seguridad del contenido

No existen columnas para tokens de invitación, claves, contraseñas, JWT, enlaces de invitación ni contenido renderizado. Cuando el consumidor necesite el token cifrado para la entrega, tendrá que persistirlo con una estrategia explícita: conservar el `protectedToken` cifrado tal como llega, con su `keyId`, y descifrarlo solo en memoria en el momento del envío. Así se hace: `notification_payloads.protected_data` conserva el `protectedToken` cifrado y el worker lo descifra solo en memoria; se borra al pasar a `SENT` o `EXPIRED` y lo limpia periódicamente `NotificationPayloadCleanupService`.

`toString()` de `Notification` y de `Notification.Draft` no incluye el destinatario ni el `correlationId`. Los mensajes de validación nombran el campo, nunca su valor.

### Comportamiento de dominio

- `Notification.create(Draft, Instant now)` es la única forma de crear una notificación. Valida todos los campos y la deja en `PENDING` con `attempts = 0` y `nextAttemptAt = createdAt = updatedAt = now`. `sentAt`, `lastErrorCode` y el lease quedan en `null`.
- `NotificationType` declara qué referencias exige cada tipo. `COMPANY_INVITATION` exige `companyId`, `referenceId` (id de la invitación) y `expiresAt`.
- Consultas: `isExpired(now)` (vence exactamente en `expiresAt`), `isPending()` e `isTerminal()`.
- Transiciones disponibles: `cancel(now)` (`PENDING → CANCELLED`) y `expire(now)` (`PENDING → EXPIRED`, solo si ya venció). Primero validan y después modifican, para que una transición rechazada no deje estado parcial.
- No hay setters públicos. Las transiciones de envío (`PROCESSING`, `SENT`, `FAILED`, reintentos) las implementa el worker con SQL condicional por `claim_id`, como hace el Outbox Publisher ([notification-delivery-worker.md](notification-delivery-worker.md)).

## Estados

| Estado | Significa | No significa |
|---|---|---|
| `PENDING` | Registrada y disponible desde `nextAttemptAt`. | Que se haya intentado enviar. |
| `PROCESSING` | Reclamada temporalmente por un worker (lease + `claimId`). | Que se haya enviado. |
| `SENT` | El proveedor SMTP **aceptó** el mensaje. | Que el destinatario lo recibiera o lo leyera. |
| `FAILED` | Fallo terminal o reintentos agotados. | Que no pueda recuperarse administrativamente en el futuro. |
| `CANCELLED` | Cancelada antes de enviarse. | |
| `EXPIRED` | Perdió vigencia antes de enviarse. | Que la invitación esté `EXPIRED` en Company Service. |
| `DELIVERY_UNKNOWN` | Se inició la transmisión SMTP y no se sabe si fue aceptada. | Que haya fallado: el correo pudo llegar. No se reenvía automáticamente. |

`SENT`, `FAILED`, `CANCELLED`, `EXPIRED` y `DELIVERY_UNKNOWN` son terminales para el procesamiento automático. No existen `DELIVERED`, `OPENED` ni `BOUNCED`, porque ningún proveedor integrado permite verificarlos.

### `PUBLISHED`, `SENT` y `DELIVERED`

| Término | Dónde | Garantía |
|---|---|---|
| `PUBLISHED` | `outbox_events` de Company Service | Kafka confirmó el registro (`acks=all`). |
| `SENT` | `notifications` de Notification Service | El servidor SMTP aceptó el mensaje. |
| `DELIVERED` | No existe | Requeriría webhooks o DSN del proveedor; no implementado. |

## Canales, tipos y plantillas

Son conceptos distintos:

| Concepto | Valor inicial | Dónde |
|---|---|---|
| Tipo de evento | `company.invitation.created` (v1) | `CompanyInvitationCreatedEvent.EVENT_TYPE` |
| Topic Kafka | `company.invitation.delivery.v1` | `company.outbox.topics.invitation-delivery` |
| Tipo de notificación | `COMPANY_INVITATION` | `NotificationType` |
| Canal | `EMAIL` | `NotificationChannel` (SMS, PUSH e IN_APP cuando existan) |
| Plantilla | `company-invitation`, versión 1 | `templateKey` / `templateVersion`; recursos en `templates/notifications/company-invitation/v1/<idioma>/` ([detalle](notification-email-rendering.md#3-organización-versionado-e-idiomas)) |
| Estado de procesamiento | `PENDING`… | `NotificationStatus` |

## Identificadores e idempotencia

- `eventId` (Kafka) → `sourceEventId`. `id` es el id de la notificación y `referenceId` el de la invitación. Son tres identificadores independientes.
- El Outbox Publisher entrega **at-least-once**: el mismo evento puede llegar más de una vez con el mismo `eventId`.
- **Unicidad de la entrega:** índice único `uk_notifications_source_delivery (source_event_id, type, channel, recipient)`.
  - Se incluye `type` respecto a la propuesta `(source_event_id, channel, recipient)` para que un mismo evento pueda generar en el futuro dos notificaciones de tipos distintos al mismo destinatario sin violar la restricción. Un duplicado del mismo evento produce el mismo tipo, así que sigue bloqueado.
  - `recipient` se compara normalizado: `Ana@Example.com` y `ana@example.com` son la misma entrega.
  - Un evento puede producir varias entregas (otro destinatario, canal o tipo). Por eso `findBySourceEventId…` devuelve una lista y la entrega concreta se busca con `findBySourceEventIdAndTypeAndChannelAndRecipient` (`Optional`).
  - `source_event_id` es NOT NULL: hoy toda notificación nace de un evento. Una notificación sin evento (p. ej. administrativa) requerirá decidir explícitamente su clave de idempotencia; un `NULL` anularía la unicidad en PostgreSQL.
- Esta restricción es una **protección adicional**, no un sustituto del Inbox Pattern. Cada evento consumido se registra en `inbox_events` (único por `(consumer_name, event_id)`) y, en la **misma transacción**, se crean las notificaciones. El offset se confirma solo después del commit. Ver [notification-inbox.md](notification-inbox.md).

## Restricciones e índices (`db/notifications.sql`)

Se sigue la estrategia existente del proyecto: Hibernate `ddl-auto: update` crea tablas y columnas, y un script SQL idempotente (`spring.sql.init`, tras la DDL de Hibernate gracias a `defer-datasource-initialization`) añade lo que Hibernate no expresa. No hay Flyway en el proyecto.

| Nombre | Regla |
|---|---|
| `uk_notifications_source_delivery` | Índice único `(source_event_id, type, channel, recipient)`. También sirve a las búsquedas por `source_event_id`, así que no hay índice duplicado. |
| `idx_notifications_pending` | `(next_attempt_at, created_at, id) WHERE status = 'PENDING'`. |
| `idx_notifications_processing_lease` | `(locked_until) WHERE status = 'PROCESSING'`. |
| `ck_notifications_attempts` | `attempts >= 0`. |
| `ck_notifications_template_version` | `template_version > 0`. |
| `ck_notifications_text_fields` | Textos obligatorios no vacíos; los opcionales, nulos o no vacíos. |
| `ck_notifications_company_id` | `company_id IS NULL OR company_id > 0`. |
| `ck_notifications_dates` | `updated_at >= created_at`, `expires_at > created_at`, `sent_at >= created_at`. |
| `ck_notifications_sent` | `SENT` ⇔ `sent_at` informado. |
| `ck_notifications_claim` | `PROCESSING` ⇔ `locked_by`, `locked_until` y `claim_id` informados. |
| `ck_notifications_claimed_attempts` | `PROCESSING`, `SENT` o `DELIVERY_UNKNOWN` ⇒ `attempts > 0`. |
| `ck_notifications_delivery_started` | `delivery_started_at` solo en `PROCESSING`/`SENT`/`DELIVERY_UNKNOWN`/`FAILED`; obligatorio en `DELIVERY_UNKNOWN`. |
| `ck_notifications_smtp_message_id` | `smtp_message_id` solo en `SENT`/`DELIVERY_UNKNOWN`, no vacío. |
| `notifications_status_check` | Recreado por `notifications.sql` para admitir `DELIVERY_UNKNOWN`. |
| `notifications_{status,channel,type}_check` | Los genera Hibernate para los enumerados. |

Ningún índice parcial usa la hora actual. No se crean índices por `reference_id` ni por `type` hasta que exista una consulta que los necesite.

## Configuración

`src/main/resources/application.yml` solo define el nombre y la importación de Config Server. El resto está en `config-data/notification-service.yml`:

| Propiedad | Valor por defecto | Variable |
|---|---|---|
| `server.port` | `8085` (libre: 8081 config, 8082 gateway, 8083 company, 8084 user) | `PORT` |
| `spring.datasource.url` | `jdbc:postgresql://localhost:5432/sanigest_notification` | `NOTIFICATION_DB_URL` |
| `spring.datasource.username` | `notification_service` | `NOTIFICATION_DB_USERNAME` |
| `spring.datasource.password` | sin valor por defecto | `NOTIFICATION_DB_PASSWORD` |
| `spring.jpa.hibernate.ddl-auto` | `update` | `NOTIFICATION_DDL_AUTO` |
| `spring.mail.host` / `port` | `localhost` / `1025` | `NOTIFICATION_SMTP_HOST` / `NOTIFICATION_SMTP_PORT` |
| `spring.mail.properties.mail.smtp.connectiontimeout` / `timeout` / `writetimeout` | 5000 / 10000 / 10000 ms | `NOTIFICATION_SMTP_*_TIMEOUT_MS` |
| `notification.mail.enabled` / `mode` | `false` / `CAPTURE` | `NOTIFICATION_MAIL_ENABLED` / `NOTIFICATION_MAIL_MODE` ([detalle](notification-email-delivery.md#3-configuración)) |
| `notification.mail.from-address` | `notifications@sanigest.local` | `NOTIFICATION_MAIL_FROM` |
| `notification.mail.from-name` | `SaniGest` | `NOTIFICATION_MAIL_FROM_NAME` |
| `spring.datasource.hikari.connection-timeout` / `socketTimeout` | 5000 ms / 30 s | `NOTIFICATION_DB_CONNECTION_TIMEOUT` / `NOTIFICATION_DB_SOCKET_TIMEOUT_SECONDS` |
| `notification.kafka.*` | ver [notification-inbox.md §11](notification-inbox.md#11-consumer-group-y-configuración) | `KAFKA_BOOTSTRAP_SERVERS`, `NOTIFICATION_KAFKA_*`, `COMPANY_INVITATION_DELIVERY_TOPIC` |
| `notification.frontend.base-url` / `invitation-accept-path` | `http://localhost:3000` / `/invitations/accept` | `SANIGEST_FRONTEND_BASE_URL` ([reglas](notification-email-rendering.md#4-enlace-de-invitación)) |
| `notification.templates.default-locale` / `default-time-zone` / `cache-enabled` | `es-DO` / `America/Santo_Domingo` / `true` | `NOTIFICATION_TEMPLATE_CACHE_ENABLED` |
| `notification.invitation.decryption.*` | `enabled=false`, sin claves | `NOTIFICATION_INVITATION_DECRYPTION_ENABLED`, `INVITATION_ENCRYPTION_KEY_ID`, `INVITATION_ENCRYPTION_KEY`, `INVITATION_DECRYPTION_PREVIOUS_KEYS` ([detalle](notification-invitation-decryption.md#5-resolución-de-claves-por-keyid)) |

`spring.jpa.open-in-view` está desactivado y el apagado es *graceful* (`spring.lifecycle.timeout-per-shutdown-phase`, 20 s por defecto).

### Validación al arrancar

- `NotificationMailProperties` (`@Validated`): `from-address` obligatorio, `@ValidEmail` y como máximo 254 caracteres; `from-name` obligatorio, como máximo 100 caracteres y sin caracteres de control (evita inyectar cabeceras).
- `MailConfiguration`: exige `spring.mail.host`, un puerto entre 1 y 65535 y los tres timeouts SMTP como enteros positivos; en modo `CAPTURE` rechaza hosts no locales o no autorizados, credenciales, TLS, proxy, `smtps`, JNDI y remitentes de dominios reales ([§6](notification-email-delivery.md#6-prevención-de-entregas-reales)). Los mensajes nombran la propiedad, no su valor.
- `FrontendProperties` y `NotificationTemplateProperties`: URL pública segura (https salvo loopback, sin credenciales, consulta ni fragmento, sin hosts internos), locale y zona válidos. `NotificationTemplateConfiguration` comprueba que existen todas las plantillas del catálogo.
- **No se abre ninguna conexión SMTP** ni se envía nada al arrancar.

## SMTP y Mailpit

- **Desarrollo:** se reutiliza el Mailpit existente (el mismo que usa Keycloak). Dentro de Docker es `mailpit:1025`, sin autenticación ni TLS, y la interfaz web está en `http://127.0.0.1:8025`. No se crea otro servidor.
- `SmtpEmailSender` usa el `JavaMailSender` autoconfigurado; **solo** puede entregar a Mailpit (modo `CAPTURE`). Nada lo invoca todavía y la prueba de arranque verifica que no hay `send`. Detalle en [notification-email-delivery.md](notification-email-delivery.md).
- **Producción** requerirá:
  - Un proveedor SMTP autorizado y credenciales mediante secretos (`spring.mail.username` y `spring.mail.password` por entorno, nunca en `config-data`).
  - TLS obligatorio (`mail.smtp.starttls.enable=true` y `mail.smtp.starttls.required=true`, o SMTPS).
  - Un remitente autorizado, con SPF, DKIM y DMARC en el dominio.
  - Gestión de rebotes y quejas si se quieren estados como `BOUNCED`.

## Docker

- **Imagen:** `services/notification-service/Dockerfile`, multi-stage con las mismas imágenes base que el resto (`maven:3.9.11-eclipse-temurin-21` y `eclipse-temurin:21-jre-alpine`). Solo instala la librería `validation`. Corre con el usuario no root `10001:10001`. `EXPOSE 8085`.
- **`notification-db`:** `postgres:17` (la misma versión que las demás bases) con base `sanigest_notification`, usuario `notification_service`, contraseña desde `.env`, volumen propio `notification-db-data` y healthcheck `pg_isready`. **No publica puerto al host.**
- **`notification-service`:**
  - Variables de entorno de Config Server, Eureka, base de datos, `NOTIFICATION_MAIL_ENABLED=true`, `NOTIFICATION_MAIL_MODE=CAPTURE`, `NOTIFICATION_SMTP_HOST=mailpit` y `NOTIFICATION_SMTP_PORT=1025`.
  - Espera a `notification-db` healthy y a que arranquen Config Server y Eureka.
  - Healthcheck: `wget` a `/actuator/health/liveness`.
  - **No publica puertos al host.** Para verificarlo desde la red interna: `docker exec <contenedor> wget -qO- http://localhost:8085/actuator/health`.
- Company Service **no** depende de Notification Service, ni al revés. Tampoco se crea otro broker Kafka ni otro Mailpit, y Gateway no tiene rutas hacia este servicio.

### Credenciales locales

`compose.yml` exige `NOTIFICATION_DB_PASSWORD`, igual que las demás bases. Hay que añadirla al `.env` local con un valor propio (ver `.env.example`). PostgreSQL solo la aplica al **crear** el volumen `notification-db-data`; para cambiarla después hay que ejecutar `ALTER USER notification_service PASSWORD '...'` dentro de la base. No hay que borrar el volumen.

## Eureka

El servicio se registra como `NOTIFICATION-SERVICE` (`spring.application.name=notification-service`), puerto 8085, con la configuración común `eureka.client.service-url.defaultZone`. Al apagarse se desregistra (`deregister status: 200`). Eureka no es un mecanismo de autorización: el servicio no recibe tráfico de negocio y Gateway no lo enruta.

## Health checks

| Endpoint | Contenido | Uso |
|---|---|---|
| `GET /actuator/health` | Estado agregado, sin detalles (`show-details: never`). | Diagnóstico. |
| `GET /actuator/health/liveness` | Solo el estado interno de la aplicación. | Healthcheck del contenedor. Una caída de PostgreSQL, Kafka o SMTP **no** provoca reinicios. |
| `GET /actuator/health/readiness` | `readinessState` + `db` (PostgreSQL). | Disponibilidad para trabajar. No oculta fallos de PostgreSQL. |
| `GET /actuator/info` | Información de la aplicación. | |

`management.health.mail.enabled=false` desactiva explícitamente el indicador de Spring Mail, que abriría una conexión SMTP en cada consulta. SMTP no debe condicionar la salud del servicio: una caída de Mailpit no impide arrancar ni consumir de Kafka ([§11](notification-email-delivery.md#11-health-checks)). Kafka no está en el classpath, así que no aporta ningún indicador.

## Seguridad

- Servicio interno, sin endpoints de negocio, rutas en Gateway ni cliente Keycloak propio.
- **Superficie HTTP** (`SecurityConfig`): solo `GET /actuator/health`, `/actuator/health/**` y `/actuator/info`. Cualquier otra ruta o método recibe 403, sin sesiones, login de formulario ni HTTP Basic. Se excluye `UserDetailsServiceAutoConfiguration`, así que no hay usuario en memoria ni contraseña generada en los logs.
- **Actuator** expone solo `health,info`. `env`, `configprops`, `beans` y `heapdump` no están expuestos y además se deniegan.
- **JWT:** no se reutiliza el `SecurityConfig` JWT de la librería `security`, porque ningún usuario llama a este servicio. Si en el futuro se exponen operaciones, deberán protegerse con la estrategia JWT común.
- Sin secretos en archivos versionados. Las claves AES de invitaciones llegan **solo** por variables de entorno (`INVITATION_ENCRYPTION_KEY*`, `INVITATION_DECRYPTION_PREVIOUS_KEYS`), y solo a Company Service y a este servicio. Ver [notification-invitation-decryption.md](notification-invitation-decryption.md).
  - Tendrá que admitir varios `keyId` durante una rotación.
- **Logs:** nombre del servicio, arranque, conexión a PostgreSQL y registro en Eureka. Nunca contraseñas, tokens, JWT, claves, correos completos ni contenido de mensajes.

## Consumidor Kafka

Implementado con Inbox Pattern: consumer group `sanigest-notification-service-v1`, `enable.auto.commit=false`, commit por registro tras el commit de PostgreSQL, backoff con jitter y cuarentena sin payload. Detalle completo en [notification-inbox.md](notification-inbox.md).

En Docker Compose usa el listener interno `kafka:19092`, sin puertos nuevos. No depende de Kafka para arrancar (`depends_on` no incluye `kafka`): el consumidor reintenta en su propio hilo. Se desactiva con `NOTIFICATION_KAFKA_ENABLED=false`.

## Worker de entrega (implementado)

Detalle completo en [notification-delivery-worker.md](notification-delivery-worker.md). Sigue el modelo del Outbox Publisher:

1. Reclamar con `FOR UPDATE SKIP LOCKED` sobre `idx_notifications_pending` y los leases vencidos (`idx_notifications_processing_lease`), con un `claim_id` nuevo en cada reclamación.
2. Enviar sin ninguna transacción abierta.
3. Cerrar con un `UPDATE … WHERE claim_id = :claimId` (`SENT`, reintento con backoff y jitter, o `FAILED` con `last_error_code`).
4. Marcar como `EXPIRED` las notificaciones vencidas antes de enviarlas.
5. Registrar `delivery_started_at` antes de SMTP: un lease vencido después de ese punto termina en `DELIVERY_UNKNOWN`, nunca en reenvío.

`@Version` protege las modificaciones mediante JPA, pero **no** elimina todas las carreras. La exclusión entre workers depende del `claim_id`.

## Pruebas

| Clase | Tipo | Cobertura |
|---|---|---|
| `NotificationTest` (27) | Unitaria, fechas fijas | Creación válida, estado inicial, normalización y validación del destinatario, campos obligatorios, referencias por tipo, versión de plantilla, expiración (incluido el instante exacto), estados terminales, `cancel`, `expire` y `createExpired`, `toString` sin datos personales. |
| `NotificationPayloadTest` (4) | Unitaria | Versión, objetos JSON obligatorios, `clearProtectedData` idempotente, `toString` sin contenido. |
| `NotificationKafkaPropertiesTest` (4) | Unitaria (binder) | Valores por defecto, `enable.auto.commit=false` y claves protegidas, validaciones, `toString` sin secretos. |
| `NotificationRepositoryTest` (9) | PostgreSQL 17 (Testcontainers) | TC-01 a TC-07 de la etapa anterior; ahora TC-07 verifica las cuatro tablas propias del servicio. |
| `MailConfigurationTest` (10) | Contexto mínimo, sin red | Remitente válido e inválido (incluida la inyección CRLF), timeouts, host y puerto, y la política CAPTURE (hosts externos, credenciales, TLS, modo `REAL`). |
| Envío | | `SmtpEmailSenderTest` (21), `SmtpEmailSenderProtocolTest` (6), `MailpitEmailIntegrationTest` (10, Mailpit real). Ver [notification-email-delivery.md §14](notification-email-delivery.md#14-pruebas). |
| `NotificationServiceApplicationTest` (5) | Contexto completo + PostgreSQL | Arranque, `notifications.sql` e `inbox.sql`, SMTP sin `send`, sin beans Kafka con el consumidor desactivado, sin scheduling, health y endpoints cerrados. |
| Descifrado | | `DecryptionKeyProviderTest`, `InvitationTokenDecryptionServiceTest`, `DecryptedInvitationTokenTest`, `NotificationSecretResolverTest`, `InvitationDecryptionConfigurationTest`, `InvitationCryptoInteroperabilityTest`, `InvitationDecryptionKafkaIntegrationTest`. Ver [notification-invitation-decryption.md §16](notification-invitation-decryption.md#16-pruebas). |
| Renderizado | | `InvitationLinkBuilderTest` (51), `NotificationTemplateEngineTest` (26), `TemplateSecurityTest` (36), `CompanyInvitationEmailRendererTest` (19), `CompanyInvitationRenderingIntegrationTest` (5). Ver [notification-email-rendering.md §14](notification-email-rendering.md#14-pruebas). |
| Inbox y Kafka | | `EventValidatorTest` (33), `InboxEventServiceTest` (16), `CompanyInvitationKafkaConsumerTest` (15), `InboxPostgresIntegrationTest` (11), `InboxKafkaIntegrationTest` (7) y el E2E `CompanyToNotificationE2ETest` en company-service. Ver [notification-inbox.md §15](notification-inbox.md#15-pruebas). |

## Pendiente antes de producción

- Kafka con TLS/SASL y ACL de solo lectura; retención del topic, de `inbox_events` y de la cuarentena; procedimiento para revisar la cuarentena ([notification-inbox.md §14](notification-inbox.md#14-seguridad-antes-de-producción)).
- Revisión operativa de `DELIVERY_UNKNOWN`/`FAILED` y alertas del worker. Las plantillas existen; faltan pruebas en clientes de correo reales ([notification-email-rendering.md §17](notification-email-rendering.md#17-pendiente-antes-de-producción-y-riesgos)).
- Gestión de la clave de descifrado en KMS o Vault (la rotación local por `keyId` ya existe) y autorización del topic (ACL de solo lectura para este servicio).
- SMTP de producción con TLS, credenciales por secretos y SPF/DKIM/DMARC.
- Retención y limpieza de `notifications`, y un procedimiento administrativo para `FAILED`.
- Migraciones versionadas: `ddl-auto: update` más scripts idempotentes es la estrategia actual del proyecto, pero no ofrece historial ni *rollback*. Los `CHECK` de enumerados que genera Hibernate no se actualizan solos al añadir valores (por ejemplo, un nuevo `NotificationType`) y habrá que modificarlos explícitamente.
- Exportar métricas (Prometheus u otro) y trazas.
