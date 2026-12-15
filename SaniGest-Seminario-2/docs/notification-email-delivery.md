# Notification Service: envío de correos (EmailSender, SMTP y Mailpit)

> **Alcance.** Esta etapa añade la infraestructura reutilizable de **envío**: `EmailSender`, su implementación SMTP
> (`SmtpEmailSender` sobre `JavaMailSender`), la clasificación de errores y la configuración de desarrollo contra
> **Mailpit**. Todo correo queda **capturado** en Mailpit: no hay proveedores reales, cuentas reales ni entrega a
> Internet. `EmailSender` lo invoca el `NotificationDeliveryWorker` (reclamación, reintentos, `SENT`, expiración y
> limpieza de secretos), descrito en [notification-delivery-worker.md](notification-delivery-worker.md). No hay endpoints.

Documentos relacionados: [notification-service.md](notification-service.md),
[notification-email-rendering.md](notification-email-rendering.md),
[notification-invitation-decryption.md](notification-invitation-decryption.md),
[notification-inbox.md](notification-inbox.md).

## 1. Arquitectura y responsabilidades

| Responsabilidad | Componente | Paquete |
|---|---|---|
| Contrato de envío (un correo renderizado, un destinatario, un intento) | `EmailSender` | `delivery` |
| Envío SMTP con Jakarta Mail | `SmtpEmailSender` | `delivery` |
| Aceptación del servidor SMTP | `EmailDeliveryResult` | `delivery` |
| Error controlado y su clasificación | `MailDeliveryException`, `MailDeliveryFailure`, `SmtpFailureClassifier` | `delivery` |
| Destinos SMTP permitidos (modo CAPTURE) | `SmtpTargetPolicy` | `delivery` |
| Métricas | `EmailDeliveryMetrics` | `delivery` |
| Configuración tipada y validación al arrancar | `NotificationMailProperties`, `MailDeliveryMode`, `MailConfiguration` | `config` |
| `JavaMailSender` | autoconfiguración de Spring Boot (`spring.mail.*`) | — |
| Contenido a enviar | `RenderedEmail` (ya existente, sin cambios) | `rendering` |

**`EmailSender` sí:** valida el `RenderedEmail`, construye el MIME con el remitente configurado, lo entrega y devuelve la
aceptación, o lanza `MailDeliveryException` con un motivo acotado.

**`EmailSender` no:** renderiza, descifra, genera enlaces, consulta PostgreSQL, abre transacciones, cambia el estado de
`Notification`, reintenta, ni habla con Kafka, Outbox/Inbox, Keycloak, Company Service o User Service. Su constructor
solo recibe `JavaMailSender`, `NotificationMailProperties`, `MailProperties`, `EmailDeliveryMetrics` y `Clock`
(verificado por `SmtpEmailSenderTest.t26`).

### Diagrama de componentes

```text
┌───────────────────────────── Notification Service ─────────────────────────────┐
│                                                                                │
│  [futuro] NotificationDeliveryWorker                                           │
│        │ RenderedEmail (de CompanyInvitationEmailRenderer)                     │
│        ▼                                                                       │
│  EmailSender ◄── SmtpEmailSender ──► SmtpTargetPolicy (CAPTURE: solo local)    │
│                      │   ├─► EmailDeliveryMetrics (Micrometer)                 │
│                      │   └─► SmtpFailureClassifier ─► MailDeliveryException    │
│                      ▼                                                         │
│               JavaMailSender (Spring Boot autoconfig, spring.mail.*)           │
│                      │  Jakarta Mail API 2.1 / Angus Mail 2.0                  │
│  MailConfiguration (valida al arrancar; nunca conecta)                         │
└──────────────────────┼─────────────────────────────────────────────────────────┘
                       │ SMTP sin TLS ni auth, red interna (mailpit:1025)
                       ▼
                 ┌──────────┐  HTTP 127.0.0.1:8025 (UI + API)   ┌────────────────┐
                 │ Mailpit  │◄──────────────────────────────────│ Desarrollador  │
                 │ (captura)│                                   └────────────────┘
                 └──────────┘
                       ▲ SMTP mailpit:1025 (configuración propia del realm)
                 ┌──────────┐
                 │ Keycloak │  verificación de correo, recuperación de contraseña
                 └──────────┘
```

Keycloak y Notification Service **comparten el servidor Mailpit, nada más**: ninguno llama al otro, no comparten
credenciales ni configuración, y una caída de uno no afecta al otro.

### Diagrama de secuencia (un envío)

```text
Llamador         SmtpEmailSender            JavaMailSender (Jakarta Mail)          Mailpit
   │ send(email)        │                              │                              │
   │───────────────────►│ enabled? modo CAPTURE?       │                              │
   │                    │ destino autorizado?          │  (sin conexión si algo falla)│
   │                    │ destinatario/asunto/contenido│                              │
   │                    │ createMimeMessage()─────────►│                              │
   │                    │ From, To, Subject, Date,     │                              │
   │                    │ Message-ID, multipart/alt    │                              │
   │                    │ send(message) ──────────────►│ EHLO, MAIL FROM, RCPT TO ───►│
   │                    │                              │ DATA … "." ─────────────────►│
   │                    │                              │◄──────────── 250 Ok: queued  │
   │                    │◄─────────────────────────────│ QUIT                         │
   │◄── EmailDeliveryResult(messageId, acceptedAt, CAPTURE)                           │
   │                    │                              │                              │
   │   (fallo) ◄── MailDeliveryException(failure, smtpReplyCode, causeType)           │
```

## 2. Keycloak frente a Notification Service

| | Keycloak | Notification Service |
|---|---|---|
| Correos | Verificación de correo, recuperación de contraseña, acciones de identidad | Invitaciones empresariales; en el futuro, notificaciones comerciales y financieras, recordatorios y alertas |
| Configuración SMTP | `smtpServer` del realm (`infrastructure/keycloak/realm-sanigest.json`) | `spring.mail.*` + `notification.mail.*` (`config-data/notification-service.yml`) |
| Remitente | `no-reply@sanigest.local` | `notifications@sanigest.local` |
| Servidor (desarrollo) | `mailpit:1025`, sin auth, SSL ni STARTTLS | el mismo |

Las invitaciones **no** se envían a través de Keycloak (ni como acción de usuario ni por su API de administración):
Notification Service no usa credenciales ni endpoints de Keycloak para enviar.

### Configuración SMTP del realm (verificada, sin cambios)

`realm-sanigest.json` ya contiene `host: mailpit`, `port: 1025`, `from: no-reply@sanigest.local`, `auth`, `ssl` y
`starttls` en `false`. No se modificó el realm (ni usuarios, clientes, roles, políticas, JWT, flujos ni la verificación
obligatoria de correo); `MailpitEmailIntegrationTest.tc08` comprueba estos valores.

**Importante:** Keycloak solo aplica el JSON al **importar** el realm por primera vez. Si el realm ya existe en el
volumen `keycloak-db-data`, editar el JSON no lo actualiza. Para revisarlo o corregirlo sin borrar volúmenes:
Admin Console (`http://localhost:8080`) → realm `sanigest` → **Realm settings** → **Email** → *Connection & Authentication*:
Host `mailpit`, Port `1025`, Encryption sin SSL ni StartTLS, Authentication desactivada; *Template*: From
`no-reply@sanigest.local` → **Save** → **Test connection** (envía un correo de prueba al correo del administrador, que
queda en Mailpit).

## 3. Configuración

### `spring.mail.*` (MailProperties de Spring Boot; no se duplica en `NotificationMailProperties`)

```yaml
spring:
  mail:
    host: ${NOTIFICATION_SMTP_HOST:localhost}
    port: ${NOTIFICATION_SMTP_PORT:1025}
    protocol: smtp
    default-encoding: UTF-8
    test-connection: false          # no conecta al arrancar
    properties:
      mail:
        smtp:
          auth: false
          starttls: { enable: false, required: false }
          ssl: { enable: false }
          connectiontimeout: ${NOTIFICATION_SMTP_CONNECT_TIMEOUT_MS:5000}   # ms (Jakarta Mail)
          timeout: ${NOTIFICATION_SMTP_READ_TIMEOUT_MS:10000}
          writetimeout: ${NOTIFICATION_SMTP_WRITE_TIMEOUT_MS:10000}
        debug: false                # nunca true: vuelca cabeceras y cuerpo (con el enlace)
```

Los timeouts son milisegundos, obligatorios y positivos (`MailConfiguration` rechaza ausentes, cero o no numéricos):
nunca hay esperas infinitas. No hay contraseñas SMTP.

### `notification.mail.*` (`NotificationMailProperties`)

| Propiedad | Por defecto | Variable | Validación |
|---|---|---|---|
| `enabled` | `false` | `NOTIFICATION_MAIL_ENABLED` | Con `false`, `send` falla con `MAIL_DISABLED` sin abrir conexión. |
| `mode` | `CAPTURE` | `NOTIFICATION_MAIL_MODE` | Único valor del enum `MailDeliveryMode`; `REAL` u otro valor impide arrancar. Vacío = `CAPTURE`. |
| `from-address` | `notifications@sanigest.local` | `NOTIFICATION_MAIL_FROM` | Obligatorio, `@ValidEmail`, ASCII, ≤ 254. En CAPTURE, dominio local o reservado (`.local`, `.localhost`, `.test`, `.example`, `.invalid`, `example.com/net/org`). |
| `from-name` | `SaniGest` | `NOTIFICATION_MAIL_FROM_NAME` | Obligatorio, ≤ 100, sin caracteres de control. |
| `allowed-smtp-hosts` | `localhost`, `127.0.0.1`, `mailpit` | — (a propósito sin variable) | No vacía; cada host debe ser local (ver §6). |

`compose.yml` fija `NOTIFICATION_MAIL_ENABLED=true`, `NOTIFICATION_MAIL_MODE=CAPTURE`, `NOTIFICATION_SMTP_HOST=mailpit` y
`NOTIFICATION_SMTP_PORT=1025`. El perfil de pruebas (`src/test/resources/application.yml`) deja `enabled: false`.

### Dependencias Maven

Solo `spring-boot-starter-mail` (ya presente; versión administrada por Spring Boot 4.1.2): `spring-context-support`
7.0.x, `jakarta.mail-api` 2.1.5 (compilación) y `angus-mail` 2.0.5 (runtime). El código de producción solo usa la API de
Jakarta Mail; el código de respuesta SMTP se lee con el accesor público `getReturnCode()` sin importar clases de Angus.
No se añadió ninguna otra librería de correo. `JavaMailSender` es el de la autoconfiguración (no se crea un
`JavaMailSenderImpl` manual). Las pruebas usan `GenericContainer` de Testcontainers (ya presente) para Mailpit.

## 4. Construcción del mensaje MIME

```text
From: SaniGest <notifications@sanigest.local>       ← solo de configuración
To: accountant@example.com                          ← RenderedEmail.recipient, único
Subject: =?UTF-8?Q?...?=                             ← RFC 2047, UTF-8
Date: <Clock>
Message-ID: <uuid-aleatorio@sanigest.local>
MIME-Version: 1.0
Content-Type: multipart/alternative; boundary=...
├── text/plain; charset=UTF-8   (quoted-printable o base64, según el contenido)
└── text/html;  charset=UTF-8
```

- `MimeMessageHelper` (sin modo multipart) fija From con nombre visible, To, Subject y Date en UTF-8; el cuerpo es un
  `MimeMultipart("alternative")` construido directamente para que la raíz sea `multipart/alternative` sin el contenedor
  `multipart/related` que añadiría `MimeMessageHelper` en modo multipart. Texto primero y HTML después (RFC 2046: el
  cliente muestra la última alternativa que soporte).
- Un único mensaje con ambas representaciones; sin adjuntos ni recursos remotos añadidos.
- Sin Reply-To, CC, BCC, Return-Path ni cabeceras adicionales: ninguna sale de datos del evento ni del usuario. El
  remitente nunca es el invitador.
- Los cuerpos se envían **tal cual** los produjo el renderer: no se vuelve a renderizar ni se modifica el enlace.

### Message-ID

`<UUID aleatorio @ dominio del remitente>`, nuevo en cada llamada:

- Jakarta Mail genera por defecto `<n.n.n.JavaMail.usuario@hostname>`, que filtra el usuario del SO y el nombre de la
  máquina; por eso se fija uno propio. `JavaMailSenderImpl` conserva un Message-ID fijado explícitamente (lee la
  cabecera, ejecuta `saveChanges()` y la restablece); `MailpitEmailIntegrationTest.tc01` lo verifica en el mensaje
  capturado y `SmtpEmailSenderProtocolTest` en los bytes transmitidos.
- No contiene token, correo, notificationId ni datos de empresa.
- El futuro worker podría pedir un identificador estable por intento (p. ej. derivado de `notificationId` + intento,
  sin exponerlo en claro) para correlacionar rebotes. **Un Message-ID repetido no evita duplicados**: ni los servidores
  SMTP ni los buzones están obligados a deduplicar por él, así que no se implementa deduplicación basada en Message-ID.

## 5. Validación del correo

Todo se **rechaza**, nunca se sanea ni se sustituye, y siempre **antes** de crear el `MimeMessage`:

| Campo | Reglas | Error |
|---|---|---|
| Destinatario | Obligatorio; ≤ 254; solo ASCII; un único `@`; sin controles, CR/LF, espacios (incluidos Unicode), `,` `;` `:` `<` `>` `(` `)` `[` `]` `"` `\`, U+2028/2029; ya canónico (`RecipientPolicy.normalize` debe devolverlo igual: minúsculas, sin espacios exteriores); `InternetAddress.parse(strict)` devuelve exactamente una dirección sin nombre visible ni grupo. | `INVALID_RECIPIENT` |
| Asunto | Obligatorio; ≤ 200 (`EmailSubjectPolicy.MAX_LENGTH`); sin controles, CR/LF, separadores Unicode ni controles bidireccionales (`EmailSubjectPolicy.isSafeFragment`, la misma política que el renderer). | `INVALID_SUBJECT` |
| Contenido | HTML y texto no vacíos; ≤ 512 Ki caracteres cada uno; sin NUL; el HTML empieza por `<!DOCTYPE html>` o `<html`. | `INVALID_EMAIL_CONTENT` |

No se admiten direcciones internacionalizadas (SMTPUTF8) en esta etapa: Company Service y `RecipientPolicy` las
normalizan, pero el envío las rechaza explícitamente en lugar de depender del soporte del servidor.

## 6. Prevención de entregas reales

Defensa en profundidad, siempre **antes** de abrir una conexión:

1. **Arranque** (`MailConfiguration`, aunque `enabled=false`): en modo CAPTURE el servicio **no arranca** si
   - algún `allowed-smtp-hosts` no es local: solo `localhost`, loopback literal (`127.x.x.x`, `::1`) o un nombre de
     servicio **sin dominio** que empiece por letra (`mailpit`). `smtp.gmail.com`, `mailpit.example.com`, `8.8.8.8`,
     `10.0.0.5` o `2130706433` (8.8.8.8 en decimal, que Java acepta como IP) se rechazan;
   - `spring.mail.host` no está en esa lista;
   - hay `spring.mail.username`/`password`, `mail.smtp.auth=true`, `starttls.enable/required=true`, `ssl.enable=true`,
     `proxy.host`/`socks.host`, protocolo distinto de `smtp` o `spring.mail.jndi-name`;
   - el remitente no usa un dominio local o reservado.
2. **Cada envío** (`SmtpEmailSender`): repite la comprobación sobre el emisor **efectivo** (`JavaMailSenderImpl`: host,
   protocolo, credenciales y propiedades reales), por si un bean se reconfigurara en tiempo de ejecución →
   `INVALID_MAIL_CONFIGURATION`, sin conexión.
3. **Modo explícito**: `MailDeliveryMode` solo tiene `CAPTURE`. Una variable `NOTIFICATION_MAIL_MODE=REAL` impide
   arrancar; habilitar un proveedor real exigirá código y validaciones nuevas, no una variable.
4. **Mailpit sin reenvío**: `compose.yml` no define `MP_SMTP_RELAY_CONFIG`, `MP_SMTP_RELAY_ALL`,
   `MP_SMTP_RELAY_MATCHING` ni `MP_SMTP_FORWARD_CONFIG` (Mailpit v1.35 solo reenvía con esos ficheros/opciones).
   `MailpitEmailIntegrationTest` comprueba `MessageRelay.Enabled=false` en `/api/v1/webui`.
5. **Datos de prueba**: solo direcciones de `example.com` (`owner@`, `admin@`, `cashier@`, `accountant@example.com`) y
   tokens sintéticos; ninguna prueba depende de buzones reales.

Los mensajes de error y los logs nombran la **propiedad**, nunca su valor (no se registran hosts ni credenciales).

## 7. Clasificación de errores

`MailDeliveryException` lleva un `MailDeliveryFailure` (etiqueta de métricas y futuro `last_error_code`), su
`Disposition`, el código de respuesta SMTP si lo hubo y el **tipo** de la causa raíz (p. ej. `SocketTimeoutException`).
**No encadena la causa ni copia su mensaje**: las excepciones de Jakarta Mail citan direcciones y respuestas del servidor.

| Failure | Disposition | Cuándo |
|---|---|---|
| `MAIL_DISABLED` | CONFIGURATION | `enabled=false`. |
| `INVALID_MAIL_CONFIGURATION` | CONFIGURATION | Destino no autorizado (§6). |
| `MAIL_AUTHENTICATION_FAILED` | CONFIGURATION | `MailAuthenticationException` (proveedores futuros). |
| `INVALID_RECIPIENT` / `INVALID_SUBJECT` / `INVALID_EMAIL_CONTENT` | PERMANENT | §5. |
| `MAIL_PREPARATION_FAILED` | PERMANENT | Fallo construyendo el MIME (`MessagingException`, `MailPreparationException`, `MailParseException`). |
| `MAIL_CONNECTION_FAILED` | TRANSIENT | Fase de conexión: rechazada, host no resoluble, red caída, saludo rechazado. |
| `MAIL_CONNECTION_TIMEOUT` | TRANSIENT | Fase de conexión con `SocketTimeoutException` (TCP o espera del saludo). |
| `MAIL_TEMPORARY_REJECTION` | TRANSIENT | Respuesta 4xx en RCPT o al final de DATA (451, 452…). |
| `MAIL_PERMANENT_REJECTION` | PERMANENT | Respuesta 5xx (550, 554…) o dirección rechazada sin código. |
| `MAIL_DELIVERY_UNKNOWN` | UNKNOWN | Ver §8. |

**Cómo se distingue la fase** (verificado en el bytecode de `JavaMailSenderImpl.doSend` de Spring 7.0 y con servidores
SMTP reales en las pruebas):

- Conexión: `MailSendException("Mail server connection failed", causa, mensajes)`, con **la misma** excepción como causa
  y en todos los mensajes fallidos → nada se transmitió.
- Transacción: `MailSendException(mensajes)` sin causa → se inspecciona la excepción del mensaje (código SMTP vía
  `getReturnCode()` en toda la cadena, incluida `MessagingException.getNextException`).
- Cierre (QUIT) tras enviar: `MailSendException(msg, causa)` sin mensajes fallidos → desconocido (no se informa éxito
  si `send` lanzó excepción).

`retryable()` es `true` solo para TRANSIENT. **`EmailSender` nunca reintenta** (una llamada = un `send`, verificado).

## 8. Resultados ambiguos y límites de SMTP

Escenario: el mensaje se transmite completo, el servidor lo acepta, y la respuesta `250` se pierde (timeout de lectura,
conexión cortada). El emisor no puede saber si se aceptó. Por eso:

- Un timeout o corte **después** de iniciar la transacción es `MAIL_DELIVERY_UNKNOWN` (no `TIMEOUT`); solo los
  timeouts de la fase de conexión se consideran "no enviado" con seguridad. Clasificar como desconocido un fallo de E/S
  durante MAIL FROM/RCPT (antes de DATA) es conservador: Jakarta Mail no expone en qué comando falló.
- `SmtpEmailSenderProtocolTest.lostResponseAfterData…` lo reproduce: el servidor guionizado recibe el mensaje completo y
  no responde; el resultado es `UNKNOWN` y no hubo segundo intento.
- **SMTP no ofrece entrega exactamente una vez.** Reintentar tras `UNKNOWN` puede duplicar el correo; la política
  (aceptar el riesgo de duplicado de una invitación frente a no enviarla) será del worker.
- **El Inbox Pattern no prueba un único envío**: evita duplicar los efectos de procesar el evento Kafka (una sola
  `Notification`), pero el envío SMTP es una operación externa independiente, posterior y no transaccional.
- `EmailDeliveryResult` solo significa "el servidor SMTP aceptó el mensaje" (en CAPTURE: Mailpit lo capturó). No
  significa recibido, leído, entregado a un buzón real ni invitación aceptada.

## 9. Seguridad de secretos

`RenderedEmail` contiene el enlace con el **token original**. En consecuencia:

- No se registran HTML, texto, enlace, token, destinatario, asunto ni el MIME. Logs: `notificationId`, plantilla, modo,
  motivo, disposición, código SMTP, tipo de causa y Message-ID. Sin trazas de pila (no se adjunta la excepción).
  `SmtpEmailSenderTest.t25` lo comprueba con un token sintético, incluida una respuesta SMTP que cita el correo y el
  token.
- No se usa `message.writeTo(System.out)`, ni `mail.debug=true`, ni archivos temporales; `RenderedEmail` no se
  serializa ni se incluye en excepciones; el contenido no se persiste en Notification DB (el emisor no tiene
  repositorios). El `MimeMessage` es local al método y se descarta al volver.
- `EmailDeliveryResult` no contiene contenido ni destinatario.
- **Mailpit almacena necesariamente el mensaje completo, incluido el enlace de invitación vigente.** Medidas:
  - interfaz web y API solo en `127.0.0.1:8025` (nunca expuestas públicamente); SMTP 1025 solo en la red interna;
  - retención acotada: `MP_MAX_MESSAGES=500` y `MP_MAX_AGE=7d` (`MAILPIT_MAX_MESSAGES`, `MAILPIT_MAX_AGE`);
  - usar solo datos ficticios; no reenviar ni compartir capturas con enlaces activos.
  Si alguna vez se publica Mailpit fuera del equipo del desarrollador, añadir autenticación (`MP_UI_AUTH_FILE`).

## 10. Límites transaccionales

`SmtpEmailSender` no tiene `@Transactional` ni repositorios (verificado por reflexión). Una conexión SMTP lenta nunca
mantiene abierta una transacción de PostgreSQL. El futuro worker deberá separar: (1) reclamar la notificación
(transacción corta), (2) cargar el payload, (3) descifrar y renderizar, (4) enviar **sin transacción**, (5) registrar el
resultado en **otra** transacción (`UPDATE … WHERE claim_id = :claimId`).

## 11. Health checks

- `management.health.mail.enabled=false` (sin cambios): el indicador de Spring Mail abriría una conexión SMTP en cada
  consulta de salud. No se añadió un indicador SMTP: una caída de Mailpit no debe marcar el servicio como no listo, y la
  disponibilidad de SMTP se observará por las métricas de fallo de conexión cuando exista el worker.
- Liveness solo depende del estado interno; readiness de PostgreSQL y del descifrado. Mailpit caído **no** provoca
  reinicios, **no** impide arrancar (`test-connection: false`, sin `depends_on`) y **no** afecta al consumidor Kafka ni
  al Inbox, que no usan el emisor.
- Ningún health check envía correos.

## 12. Observabilidad

| Métrica | Etiquetas |
|---|---|
| `sanigest.notification.email.accepted` | `mode` |
| `sanigest.notification.email.failure` | `errorCategory`, `disposition` |
| `sanigest.notification.email.duration` | `result` (`ACCEPTED`, `FAILED`) |
| `sanigest.notification.email.connection.failure` | `errorCategory` |
| `sanigest.notification.email.delivery.unknown` | — |

Nunca correo, token, invitationId, notificationId, Message-ID ni empresa como etiqueta (verificado en `t25`). Sin
dashboards en esta etapa.

## 13. Docker Compose

- **Mailpit** (existente, reutilizado): `axllent/mailpit:${MAILPIT_VERSION:-latest}`, volumen `mailpit-data`,
  `MP_DATABASE=/data/mailpit.db`; se añadieron `MP_MAX_MESSAGES` y `MP_MAX_AGE`. Sin variables de relay/forward. Puertos:
  solo `127.0.0.1:8025:8025`; 1025 sin publicar.
- **notification-service**: se añadieron `NOTIFICATION_MAIL_ENABLED` (`true` por defecto en compose),
  `NOTIFICATION_MAIL_MODE=CAPTURE` y el nuevo remitente por defecto. Sin puertos ni dependencias nuevas.
- Sin cambios en Company Service (no depende de Mailpit), Gateway, Keycloak ni volúmenes; `.env` no se modifica
  (`.env.example` documenta las variables nuevas, comentadas).

### Ejecutar Notification Service desde el IDE

El puerto SMTP de Mailpit no se publica. Si se necesita, publicarlo **deliberadamente y solo en loopback** con un
`compose.override.yml` local (no versionado):

```yaml
services:
  mailpit:
    ports:
      - "127.0.0.1:1025:1025"
```

y arrancar el servicio con `NOTIFICATION_MAIL_ENABLED=true` (host `localhost`, puerto `1025` por defecto).

## 14. Pruebas

| Clase | Tipo | Cobertura |
|---|---|---|
| `SmtpEmailSenderTest` (21) | Unitaria, `JavaMailSender` simulado, `Clock.fixed` | §25 puntos 1–28: aceptación, MIME (From, To único, Subject UTF-8 RFC 2047, Date, Message-ID, MIME-Version, `multipart/alternative` con `text/plain` y `text/html` UTF-8, sin CC/BCC/Reply-To/adjuntos), 24 destinatarios inválidos (listas, CRLF, nombres visibles, no canónicos, Unicode, longitud), asuntos inseguros, contenido inválido, deshabilitado, hosts externos y emisor efectivo, preparación, conexión, timeout, 4xx, 5xx, ambiguos, autenticación, sin secretos en logs/excepciones/métricas, sin persistencia ni `@Transactional`, sin reintentos, `RenderedEmail` intacto. |
| `SmtpEmailSenderProtocolTest` (6) | Protocolo SMTP real contra `ScriptedSmtpServer` (loopback) | Aceptación con un único RCPT y el Message-ID en el cable; conexión rechazada; saludo ausente (timeout); RCPT 451/550; fin de DATA 452/554; respuesta perdida tras DATA → `UNKNOWN` sin reintento. |
| `MailConfigurationTest` (10) | Contexto mínimo, sin red | Valores por defecto seguros, hosts externos (TC-06), listas no locales, credenciales/TLS/proxy/smtps/JNDI, modo `REAL`, dominio del remitente, rechazo aun con envío deshabilitado. |
| `MailpitEmailIntegrationTest` (10) | **Mailpit real** (Testcontainers) + API REST | TC-01 captura y estructura MIME; TC-02 plantilla real de invitación (descifrado con clave de prueba, renderer real) con HTML idéntico, empresa, rol, expiración y enlace en botón y texto; TC-03 acentos, Ñ, Unicode, emoji, €, RD$; TC-04 SMTP no disponible; TC-05 deshabilitado sin conexión; TC-06 host externo rechazado (emisor y arranque de Spring Boot); envío con el `JavaMailSender` autoconfigurado; TC-07 sin Keycloak; TC-08 realm apunta al mismo Mailpit; Mailpit sin relay. |
| `NotificationServiceApplicationTest` | Contexto completo | `EmailSender` = `SmtpEmailSender`, envío deshabilitado, sin `send` al arrancar. |

Cada prueba de Mailpit localiza su mensaje por Message-ID en un contenedor efímero propio; nunca se vacía una bandeja
compartida. **TC-08** se limita a la configuración: comprobar un correo real de Keycloak exige el stack completo (ver
§15). La compatibilidad en clientes de correo reales sigue pendiente ([rendering §17](notification-email-rendering.md#17-pendiente-antes-de-producción-y-riesgos)).

```bash
cd services/notification-service
mvn test -Dtest='SmtpEmailSender*Test,MailConfigurationTest'   # sin Docker
mvn test -Dtest=MailpitEmailIntegrationTest                     # requiere Docker
mvn verify                                                      # todo
```

## 15. Prueba manual de desarrollo

No hay endpoint de prueba SMTP ni envíos al arrancar (a propósito). La verificación manual usa las pruebas de
integración o el Mailpit de compose:

```bash
docker compose up -d mailpit
docker compose ps mailpit
docker compose logs mailpit
```

Abrir `http://localhost:8025`:

- **Bandeja**: un mensaje por envío; remitente, destinatario y asunto en la lista.
- **Mensaje**: pestañas *HTML* (diseño), *HTML Source*, *Text* (texto plano), *Headers* (From, To, Subject, Date,
  Message-ID, MIME-Version, Content-Type `multipart/alternative`) y *Raw* (MIME original con ambas partes UTF-8).
- **API**: `GET /api/v1/messages`, `GET /api/v1/message/{ID}`, `/headers`, `/raw`; `GET /api/v1/webui` muestra
  `MessageRelay.Enabled=false`.

Para ver los mensajes de las pruebas de integración en esa interfaz, basta ejecutar `MailpitEmailIntegrationTest`
(contenedor efímero, se descarta al terminar) o, para inspeccionarlos con calma, publicar el 1025 como en §13 y apuntar
un emisor local a `localhost:1025`. **Keycloak**: con el stack completo, *Realm settings → Email → Test connection* o
"olvidé mi contraseña" producen un correo de `no-reply@sanigest.local` en el mismo Mailpit, independiente de los de
`notifications@sanigest.local`.

## 16. Integración con `NotificationDeliveryWorker` (implementada)

```text
Notification PENDING
  → NotificationDeliveryWorker → claim (lease + claimId, transacción corta)
  → validar expiración
  → NotificationSecretResolver → CompanyInvitationEmailRenderer → RenderedEmail
  → EmailSender (SmtpEmailSender) → Mailpit / proveedor        ← sin transacción
  → EmailDeliveryResult | MailDeliveryException
  → actualizar Notification en otra transacción:
       aceptado → SENT (sent_at = acceptedAt), clearProtectedData
       TRANSIENT → reintento con backoff
       PERMANENT → FAILED (last_error_code = failure)
       CONFIGURATION → no consumir intentos del destinatario; alertar
       UNKNOWN → decisión explícita (riesgo de duplicado)
```

`EmailSender` no necesitó cambios. Implementado en [notification-delivery-worker.md](notification-delivery-worker.md):
polling, scheduling, reclamación con `SKIP LOCKED`, leases, fencing por `claimId`, `delivery_started_at`, `SENT`
automático, backoff con jitter, reintentos, expiración y limpieza de secretos. `UNKNOWN` se resolvió como
`DELIVERY_UNKNOWN` sin reenvío automático (`retry-ambiguous-delivery: false`).

## 17. Proveedor SMTP real (futuro)

Requerirá una decisión explícita de configuración e infraestructura: un nuevo `MailDeliveryMode` con su propia
política (TLS obligatorio con `starttls.required` o SMTPS, credenciales solo por secretos, lista de hosts del
proveedor, remitente con SPF/DKIM/DMARC), un perfil de despliegue separado del local, proveedor sin reescritura ni
seguimiento de enlaces y con retención conocida, y gestión de rebotes y quejas. La lógica de negocio solo ve
`EmailSender`.

## 18. Riesgos y limitaciones

- SMTP no garantiza exactamente una vez; `UNKNOWN` puede producir duplicados al reintentar (§8).
- La aceptación de Mailpit no valida la entregabilidad real (SPF/DKIM, filtros, reputación).
- `allowed-smtp-hosts` admite nombres de servicio sin dominio: un nombre así resuelto por un DNS interno hacia un
  relay real seguiría siendo posible; en compose solo existe `mailpit`.
- El código de respuesta SMTP se obtiene por reflexión del accesor `getReturnCode()` de Angus Mail; si otra
  implementación no lo ofrece, 4xx/5xx se degradan a `PERMANENT_REJECTION`/`UNKNOWN` (las pruebas de protocolo lo
  vigilan).
- Los `String` con el enlace viven en el heap hasta el GC (igual que en el renderizado).
- Mailpit guarda enlaces de invitación vigentes durante su retención (§9).
