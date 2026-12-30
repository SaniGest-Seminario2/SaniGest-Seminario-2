# Notification Service: enlaces de invitación y renderizado de correos

> **Alcance.** Esta etapa añade a Notification Service la **preparación** de correos: enlace de invitación seguro,
> plantillas HTML y de texto plano, asunto validado y el modelo interno `RenderedEmail`. **No envía correos**: no hay
> `EmailSender`, no se llama a `JavaMailSender.send`, no hay worker, no se cambian estados de `Notification`, no hay
> endpoints (ni de preview) y no se acepta ninguna invitación.

Documentos relacionados: [notification-service.md](notification-service.md),
[notification-invitation-decryption.md](notification-invitation-decryption.md) (token en memoria),
[notification-inbox.md](notification-inbox.md) (consumo y `template_data`), [company-invitations.md](company-invitations.md).

## 1. Arquitectura y responsabilidades

Cada responsabilidad está en un componente distinto; el motor de plantillas no conoce invitaciones, membresías ni
reglas de autorización.

| Responsabilidad | Componente | Paquete |
|---|---|---|
| Recuperar datos (TX de solo lectura → copia inmutable) | `NotificationDeliveryDataLoader` → `NotificationDeliveryData` | `rendering` |
| Elegir el renderer por tipo y canal | `NotificationRendererRegistry`, interfaz `NotificationRenderer` | `rendering` |
| Recuperar el secreto | `NotificationSecretResolver` (existente, sin cambios) | `security` |
| Generar el enlace | `InvitationLinkBuilder` → `SensitiveInvitationLink` | `links` |
| URL pública del frontend | `FrontendProperties` (`notification.frontend.*`) | `config` |
| Seleccionar la plantilla | `NotificationTemplateCatalog`, `TemplateIdentifier` | `templates` |
| Renderizar HTML y texto | `NotificationTemplateEngine` (+ `NotificationTemplateConfiguration`) | `templates`, `config` |
| Orquestar la invitación | `CompanyInvitationEmailRenderer`, `CompanyInvitationTemplateData`, `CompanyInvitationLocalization` | `templates` |
| Asunto seguro | `EmailSubjectPolicy` | `rendering` |
| Resultado | `RenderedEmail` | `rendering` |
| Errores y métricas | `RenderingFailure`, `NotificationRenderingException`, `RenderingMetrics` | `rendering` |
| Envío SMTP | `EmailSender`, `SmtpEmailSender` ([notification-email-delivery.md](notification-email-delivery.md)) | `delivery` |
| Estado de entrega | **pendiente** (`NotificationDeliveryWorker`) | — |

No se creó un paquete `dtos`: el servicio no tiene DTO públicos y `RenderedEmail` es un modelo interno.

### Diagrama de componentes

```
                         ┌──────────────── Notification Service ────────────────────────────────┐
  (futuro worker) ──────►│ NotificationDeliveryDataLoader ──TX lectura──► notifications          │
   load(id) + render     │        │ NotificationDeliveryData (sin entidades, sin protected_data)  │
                         │        ▼                                                              │
                         │ NotificationRendererRegistry ──(COMPANY_INVITATION, EMAIL)──┐         │
                         │                                                             ▼         │
                         │ CompanyInvitationEmailRenderer ◄── Clock, NotificationTemplateProperties
                         │   │ 1 valida tipo/canal/estado/vigencia                              │
                         │   │ 2 NotificationTemplateCatalog.identify(key, version, locale)      │
                         │   │ 3 snapshot template_data + CompanyInvitationLocalization + asunto │
                         │   ├──► NotificationSecretResolver ──TX lectura──► notification_payloads
                         │   │        └─► InvitationTokenDecryptionService (AES-256-GCM)        │
                         │   ├──► InvitationLinkBuilder ◄── FrontendProperties                  │
                         │   └──► NotificationTemplateEngine ─► Thymeleaf HTML │ Thymeleaf TEXT │
                         │            classpath:templates/notifications/**  (dentro del JAR)    │
                         │   ═► RenderedEmail (memoria; no se persiste)                         │
                         └──────────────────────────────────────────────────────────────────────┘
```

## 2. Motor de plantillas: Thymeleaf

El proyecto no tenía motor de plantillas. Se eligió **Thymeleaf 3.1.5** (versión administrada por Spring Boot 4.1.2):
plantillas HTML y TEXT independientes del código, escapado por defecto (`th:text`, `th:href`), renderizado fuera de
controladores MVC y organización por clave, versión e idioma.

- Dependencia directa **`org.thymeleaf:thymeleaf-spring6`** (expresiones SpEL), **sin** `spring-boot-starter-thymeleaf`:
  el starter registraría un `ViewResolver` MVC sobre `classpath:/templates/` y un `TemplateEngine` autoconfigurado que
  aquí no se necesitan. No se actualizó Spring Boot ni Spring Cloud. OGNL no entra en el classpath.
- `NotificationTemplateConfiguration` crea **dos motores aislados**: HTML (`TemplateMode.HTML`, solo resuelve `*.html`)
  y TEXT (`TemplateMode.TEXT`, solo `*.txt`). Ninguno puede procesar la plantilla del otro.
- Solo `ClassLoaderTemplateResolver` con prefijo fijo `templates/notifications/`, UTF-8 y `checkExistence=true`. No hay
  `FileTemplateResolver` ni `UrlTemplateResolver`.
- Los motores **no son beans** y no reciben el `ApplicationContext`: una plantilla no puede referenciar beans
  (`@bean`). El contexto de renderizado contiene solo `String`s; nunca entidades, mapas del payload ni objetos con
  métodos de infraestructura. Los valores de los eventos son **datos**: nunca se evalúan como expresiones (no se usa
  preprocesado `__${...}__`).
- No se construye nada con `String.replace`.

## 3. Organización, versionado e idiomas

```
src/main/resources/templates/notifications/
└── company-invitation/          ← templateKey
    └── v1/                      ← templateVersion
        ├── en/                  ← idioma
        └── es/
            ├── email.html
            └── email.txt
```

- **Catálogo cerrado** (`NotificationTemplateCatalog`): `COMPANY_INVITATION → company-invitation`, versiones `{1}`,
  idiomas `{es, en}`, idioma predeterminado `es`, variables exactas. Sin plantillas en PostgreSQL, sin CMS, sin reflexión.
- **La ruta nunca sale de datos externos.** `TemplateIdentifier.key` solo admite `[a-z0-9]` y guiones (`../`, `/`,
  `\`, `.`, `:`, `file:`, `http:` se rechazan al construirlo); el catálogo compone la ruta con **sus** valores y la
  vuelve a validar contra `<key>/v<n>/<idioma>/email.(html|txt)`.
- **Versionado estricto:** se usa la `template_version` guardada en la `Notification`. Si no existe →
  `TEMPLATE_VERSION_NOT_SUPPORTED`; nunca se sustituye por otra versión. Una versión publicada no se modifica de forma
  incompatible: un cambio de variables o de sentido crea `v2` y la `v1` se conserva para las notificaciones antiguas.
- **Idioma:** el de `data.language` del evento, que Company Service toma de la configuración de la empresa
  ([company-settings.md](company-settings.md)); si no llega, `notification.templates.default-locale` (`es-DO`). Lo usan
  `company-invitation` y `subscription-notice`. `invoice-issued` y `collection-reminder` van al cliente de la empresa y
  solo existen en español, igual que los mensajes para SaniGest (`SUPPORT_REQUEST`). Fallback:
  `es-DO → es`; `en-US → en` si existe, si no → idioma predeterminado de la plantilla (`es`). El locale efectivo conserva
  la región cuando el idioma coincide (`es-DO`) para formatear fechas. Un cambio de texto se hace en `es/` y en `en/`.
- **Arranque:** se verifica que existan todos los recursos del catálogo (`verifyResources`); si falta uno, el servicio
  no arranca. En ejecución, una plantilla ausente da `TEMPLATE_NOT_FOUND`, nunca un correo vacío.

## 4. Enlace de invitación

### Formato definitivo (v1)

```
<base-url><invitation-accept-path>#invitationId=<UUID>&token=<TOKEN>

https://app.sanigest.example/invitations/accept#invitationId=3f2b8c1e-…&token=<43 caracteres>
http://localhost:3000/invitations/accept#invitationId=…&token=…            (desarrollo local)
```

No existía un formato previo en el repositorio; se adopta el propuesto en
[notification-invitation-decryption.md §15](notification-invitation-decryption.md#15-generación-del-enlace).

### Construcción (`InvitationLinkBuilder`)

- La parte fija (`base-url` + ruta) se construye y codifica **una vez** con `UriComponentsBuilder` y se comprueba que
  coincide con la configuración validada (sin consulta, fragmento ni credenciales).
- Las partes variables tienen **alfabetos cerrados** formados solo por caracteres no reservados de RFC 3986:
  `invitationId` (UUID canónico) y el token (Base64 URL-safe, exactamente 43 caracteres, ya validado con
  `InvitationTokenFormat` al descifrar). Se revalidan carácter a carácter y se copian sin transformación: el token
  llega **idéntico**, no requiere codificación y **no se crea ningún `String` intermedio** con él.
- La firma es `build(UUID invitationId, DecryptedInvitationToken token)`: no hay forma de pasar un host o una URL.
- Rechaza `invitationId` nulo o UUID nulo, token nulo, cerrado, de otra longitud o con caracteres fuera del alfabeto
  (`+`, `/`, `#`, `&`, `%`…) → `INVALID_INVITATION_LINK`.

### Solo lo necesario

El enlace lleva `invitationId` y token. Nunca correo, rol, JWT, `tokenHash`, claves, invitador, datos fiscales ni
parámetros de analítica o seguimiento.

### URL pública (`FrontendProperties`, validada al arrancar)

| Regla | Detalle |
|---|---|
| Origen | Solo configuración de infraestructura (`SANIGEST_FRONTEND_BASE_URL`). Nunca el evento, el payload, `companyName`, usuarios ni cabeceras HTTP. |
| URI absoluta | Con esquema y host; rechaza URLs relativas o `//host`. |
| Esquemas | `https`; `http` **solo** para `localhost`, `127.0.0.1` o `[::1]`. `javascript:`, `data:`, `file:`, `ftp:`, `ws:`… se rechazan. |
| Host | Etiquetas DNS válidas con al menos un punto, o loopback. Se rechazan nombres de un solo segmento (`gateway-service`, `notification-service`: nombres internos de Docker), `*.internal` y literales IPv6 no loopback. |
| Sin credenciales, consulta ni fragmento | `user:pass@`, `?x=1`, `#frag` se rechazan. |
| Ruta | `base-url` puede tener una ruta base; `invitation-accept-path` es absoluta, con segmentos `[A-Za-z0-9._~-]`, sin `.`/`..`, sin `//`. |
| Errores | Nombran la propiedad, nunca su valor. |

Con Docker Compose el valor por defecto es `http://localhost:3000`: la dirección que abre el navegador del
desarrollador, no una URL interna de la red de Docker.

### Por qué el fragmento, y sus límites

El fragmento (`#…`) no se envía al servidor en la petición HTTP: el token no aparece en *access logs*, proxies
inversos, CDN ni en la cabecera `Referer`. **No** protege frente a: extensiones o scripts del navegador, el historial
y la sincronización del navegador, proveedores de correo o pasarelas de seguridad que reescriben, inspeccionan o abren
enlaces, copias manuales o capturas, ni frente al propio buzón del destinatario.

### Requisitos para el futuro frontend (no implementado)

1. Leer el fragmento y extraer `invitationId` y `token`.
2. Eliminarlos de la barra de direcciones de inmediato con `history.replaceState` (y servir la página con
   `Referrer-Policy: no-referrer`).
3. Conservar el secreto solo en memoria durante el flujo de autenticación/registro y aceptación (no en
   `localStorage`, analítica ni logs del cliente).
4. Mostrar una acción **explícita** "Aceptar invitación": abrir el enlace (GET) nunca acepta nada, porque algunos
   proveedores de correo abren enlaces automáticamente.
5. Enviar el token después por **POST autenticado** a Company Service, que lo validará contra `token_hash`, la
   identidad, el correo verificado y el estado real de la invitación.

## 5. Plantillas

### Variables (`company-invitation` v1)

`applicationName`, `companyName`, `recipientEmail`, `roleDisplayName`, `invitationLink`, `formattedExpiration`. El
motor exige **exactamente** ese conjunto, todos `String` no vacíos, de 2048 caracteres como máximo y sin caracteres de
control. `CompanyInvitationTemplateData` es la única fuente de variables: se mapean campos concretos del snapshot,
nunca el JSON del payload.

### HTML (`email.html`)

Estructura: encabezado con la marca tipográfica **SaniGest** (no hay logotipo oficial en el repositorio), título
"Has sido invitado a una empresa en SaniGest", saludo, empresa, rol, explicación, botón "Aceptar invitación",
expiración, enlace alternativo, aviso de seguridad y pie. Paleta propuesta (no había identidad visual definida):
`#14254D` primario, `#2563EB` botón/enlaces, `#F3F5F8` fondo, `#1F2937` texto, `#64748B` secundario, `#E5E7EB` bordes.

Compatibilidad: tablas `role="presentation"`, CSS **inline** para todo lo esencial (la única regla en `<style>` es la
adaptación móvil, que puede ignorarse sin perder legibilidad), ancho máximo 600 px, botón como celda con fondo
(`bgcolor`) + enlace, fuentes del sistema, sin JavaScript, CSS Grid, hojas o fuentes remotas, imágenes, formularios,
iframes ni píxeles de seguimiento. Los comentarios internos son de parser (`<!--/* */-->`) y no llegan al correo.
La única imagen es el QR de la factura electrónica, incluida en el propio mensaje ([invoice-email.md](invoice-email.md)).
**No se ha probado en Gmail, Outlook ni Apple Mail reales**: solo se verificó visualmente en un motor Chromium (Edge
headless) a 760 px y 520 px. Antes de producción conviene una prueba en clientes reales (p. ej. Litmus/Email on Acid o
envíos a buzones de prueba).

### Texto plano (`email.txt`)

Plantilla propia en modo TEXT (no se obtiene quitando etiquetas al HTML), con la misma información y el enlace en su
propia línea. La futura entrega usará `multipart/alternative` con ambas versiones.

### Escapado y HTML injection

- Toda variable se inserta con `th:text` o `th:href`, que escapan `& < > " '`. `th:utext` está prohibido para datos
  externos y no se usa.
- `companyName = <script>alert('test')</script>` se renderiza como
  `&lt;script&gt;alert(&#39;test&#39;)&lt;/script&gt;`. Etiquetas, imágenes, formularios, `onclick`, estilos o
  atributos inyectados se muestran como texto: el número de elementos del documento no cambia con los datos (lo
  comprueba `TemplateSecurityTest`).
- El escapado no sustituye la validación de la URL: el `href` solo puede venir de `InvitationLinkBuilder`.
- En texto plano no hay escapado (no es HTML); los valores no pueden contener saltos de línea ni controles.
- **Límite:** algunos clientes convierten en enlace texto con forma de URL (p. ej. un nombre de empresa
  `www.ejemplo.com`). El escapado impide elementos HTML, no el autolinkado del cliente.

## 6. Asunto y cabeceras

Asunto: `Has sido invitado a {companyName} en SaniGest`. `EmailSubjectPolicy` **rechaza** (no sanea) un asunto con
caracteres de control (`\p{Cc}`: CR, LF, TAB, NUL, NEL), `U+2028`/`U+2029`, controles bidireccionales
(`U+202A–U+202E`, `U+2066–U+2069`), vacío o de más de 200 caracteres → `INVALID_EMAIL_SUBJECT`, sin repetir el valor.
El asunto es texto, nunca HTML: `<b>` en el nombre aparece literal en el asunto, sin consecuencias.

El evento no controla ninguna otra cabecera: el destinatario es `Notification.recipient` (canónico y comprobado contra
el snapshot); From y nombre visible vendrán de `notification.mail.*`; no hay Reply-To, CC, BCC ni cabeceras
adicionales.

## 7. `RenderedEmail` y manejo de secretos

`RenderedEmail(notificationId, template, recipient, subject, htmlBody, textBody)`:

- Solo lo necesario para la entrega (más `notificationId` y la plantilla para trazabilidad). Sin claves, `tokenHash`,
  ciphertext, entidades ni metadatos empresariales.
- `toString()` = `RenderedEmail[notificationId=…, template=…, content=REDACTED]`. No es `Serializable`, ni entidad JPA,
  ni tiene getters JavaBean (Jackson no encuentra propiedades). No se persiste, no se cachea, no se publica en Kafka y
  no sale por REST/gRPC.

Vida del secreto durante el renderizado:

1. `DecryptedInvitationToken` (bytes, de `NotificationSecretResolver`) se usa solo para construir el enlace y se cierra
   (sobrescritura) **antes** de renderizar.
2. `SensitiveInvitationLink` guarda el enlace en un `char[]`, `toString()` redactado; se cierra al terminar de
   renderizar, también si falla.
3. `revealForRendering()` crea **un** `String` con el enlace para Thymeleaf, y el HTML y el texto renderizados lo
   contienen. Esos `String` son inmutables y **no pueden borrarse**: cerrar el token o el enlace no elimina estas
   copias. El futuro `EmailSender` debe usar el `RenderedEmail` de inmediato y descartarlo.
4. El enlace **tiene que** contener el token original: el correo no puede mantenerse secreto frente al proveedor SMTP
   ni frente al buzón del destinatario. El proveedor SMTP de producción debe elegirse con criterios de seguridad y
   privacidad (TLS, retención, ubicación de datos, reescritura de enlaces desactivada).

## 8. Roles y fechas

| `role` (contrato) | Nombre visible (es) |
|---|---|
| ADMIN | Administrador |
| BILLER | Facturador |
| CASHIER | Cajero |
| SELLER | Vendedor de mostrador |
| PURCHASING_MANAGER | Encargado de compras |
| ACCOUNTANT | Contador |
| VIEWER | Usuario de solo lectura |

Traducción explícita en `CompanyInvitationLocalization`, basada en `CompanyInvitationCreatedEvent.INVITABLE_ROLES` del
contrato compartido; no se modificó `CompanyRole` ni se depende de Company Service. OWNER y cualquier rol desconocido →
`INVALID_TEMPLATE_DATA`. Al arrancar se comprueba que cada idioma traduce todos los roles invitables.

Fechas: se muestra el `expiresAt` **original** (`Instant`), nunca "48 horas desde ahora" ni una fecha recalculada, con
`notification.templates.default-time-zone` y el locale efectivo:
`16 de diciembre de 2026 a las 10:30 a. m. (hora del Atlántico, GMT-4)`. El nombre de zona sale de los datos CLDR del
JDK: para `America/Santo_Domingo` es "hora del Atlántico" (no "hora de República Dominicana"); se añade el desfase
`GMT-4` para que no haya ambigüedad. Cambiar la zona configurada cambia ambos textos de forma coherente.

## 9. Flujo y límites transaccionales

```
worker (futuro)       Loader          Renderer                    SecretResolver        LinkBuilder   TemplateEngine
     │ load(id) ───────►│ TX solo lectura (5 s): Notification + template_data → copia; fin de TX
     │◄── data ─────────│
     │ registry.render(data, claimId) ──►│
     │                                  │ tipo, canal, estado(+claimId), now < expiresAt   ── si no: error, sin descifrar
     │                                  │ catálogo: key + versión + idioma
     │                                  │ template_data: invitación/empresa/destinatario/expiración coherentes,
     │                                  │   rol invitable, nombre de empresa válido; asunto validado
     │                                  │ resolveInvitationToken(id, claimId) ──►│ TX lectura; re-valida elegibilidad,
     │                                  │                                       │ vigencia, AAD; AES-GCM
     │                                  │◄──────────── token ───────────────────│
     │                                  │ build(invitationId, token) ──────────────────────►│
     │                                  │◄──────────── link ────────────────────────────────│ token.close()
     │                                  │ renderHtml / renderText ──────────────────────────────────────────►│
     │                                  │ link.close()
     │◄──────── RenderedEmail ──────────│   (sin escribir en PostgreSQL, sin SMTP, sin Kafka)
```

- Ninguna transacción queda abierta durante el descifrado, la generación del enlace o el renderizado; ninguna entidad
  JPA administrada sale de las transacciones de lectura.
- Se usa el **snapshot** del evento: no se consulta Company Service (el nombre mostrado es el de la empresa al crear la
  invitación) ni User Service, y no hay llamadas HTTP/gRPC.
- Notificación expirada (`now >= expiresAt`): `NOTIFICATION_EXPIRED` **antes** de descifrar. El renderer no la marca
  `EXPIRED`: esa transición será del futuro worker, que deberá volver a comprobar la vigencia justo antes de enviar.
- Hay dos lecturas cortas (cargador y resolver). Los campos usados son inmutables (`updatable = false`) y el resolver
  vuelve a validar estado, vigencia y la coherencia de `template_data` con el AAD autenticado.

## 10. Errores (`RenderingFailure`)

| Motivo | Cuándo | Reintentable |
|---|---|---|
| `NOTIFICATION_NOT_FOUND` | No existe la notificación. | No |
| `UNSUPPORTED_NOTIFICATION_TYPE` / `_CHANNEL` | Sin renderer para el tipo / canal. | No |
| `NOTIFICATION_NOT_ELIGIBLE` | SENT, CANCELLED, FAILED, EXPIRED o lease ajeno. | No |
| `NOTIFICATION_EXPIRED` | `now >= expiresAt`. | No |
| `INVALID_TEMPLATE_IDENTIFIER` / `TEMPLATE_VERSION_NOT_SUPPORTED` / `TEMPLATE_NOT_FOUND` | Clave, versión o recurso. | No |
| `INVALID_TEMPLATE_DATA` | Payload ausente, JSON inválido o duplicado, incoherente con la notificación, rol no invitable, nombre inválido, variables incorrectas. | No |
| `INVALID_INVITATION_LINK` | Componentes del enlace inválidos. | No |
| `INVALID_EMAIL_SUBJECT` | Asunto con controles o demasiado largo. | No |
| `INVITATION_DECRYPTION_FAILED` | Fallo del descifrado; lleva el `DecryptionFailure`. | Según el descifrado (p. ej. `DECRYPTION_KEY_NOT_FOUND` sí, `INVALID_AUTHENTICATION_TAG` no) |
| `TEMPLATE_RENDERING_FAILED` | Error de Thymeleaf o salida vacía. | No |

`INVALID_FRONTEND_URL` existe en la enumeración, pero en la práctica una URL inválida impide **arrancar**
(`FrontendProperties`). Las excepciones tienen mensaje fijo, sin causa encadenada ni contenido; no se modificó ningún
`ErrorMapper` público. Un fallo nunca produce un correo parcial ni cambia la notificación a SENT.

## 11. Observabilidad

| Métrica | Etiquetas |
|---|---|
| `sanigest.notification.template.render.success` | `notificationType`, `templateKey`, `templateVersion` |
| `sanigest.notification.template.render.failure` | `notificationType`, `errorCategory` |
| `sanigest.notification.template.render.duration` | `notificationType`, `result` |
| `sanigest.notification.template.not_found` | `templateKey` |
| `sanigest.notification.link.build.failure` | `errorCategory` |

Nunca `notificationId`, `eventId`, correo, token, enlace ni nombre de empresa como etiqueta. Los logs solo llevan
`notificationId`, la plantilla y el motivo; los errores de Thymeleaf se registran solo con su tipo. No hay dashboards.

## 12. Configuración

`config-data/notification-service.yml`:

```yaml
notification:
  frontend:
    base-url: ${SANIGEST_FRONTEND_BASE_URL:http://localhost:3000}
    invitation-accept-path: /invitations/accept
  templates:
    default-locale: es-DO
    default-time-zone: America/Santo_Domingo
    cache-enabled: ${NOTIFICATION_TEMPLATE_CACHE_ENABLED:true}
```

- `compose.yml` pasa `SANIGEST_FRONTEND_BASE_URL` y `NOTIFICATION_TEMPLATE_CACHE_ENABLED` al servicio (sin puertos,
  contenedores ni credenciales nuevos; Mailpit y Kafka sin cambios). `.env.example` los documenta comentados.
- Caché: `true` en producción. `false` sirve para desarrollar desde el IDE; dentro de la imagen las plantillas están en
  el JAR, así que cambiarlas exige reconstruir igualmente.
- Locale y zona inválidos, o una URL insegura, impiden arrancar.

## 13. JAR y Docker

El `Dockerfile` no necesitó cambios: copia `src` completo, Maven empaqueta los recursos en
`BOOT-INF/classes/templates/...` y la imagen solo contiene `application.jar` (sin ficheros externos, Node.js ni
navegadores). Verificado: `jar tf` lista ambas plantillas y Thymeleaf; un programa auxiliar cargó clases y plantillas
desde `jar:file:…/application.jar!/templates/...` tanto en el host como **dentro del contenedor** (Alpine, usuario
10001), con acentos y `&` correctos en UTF-8; y `CompanyToNotificationE2ETest` arrancó la imagen nueva con la
configuración versionada (readiness `UP`).

## 14. Pruebas

Datos, tokens y enlaces **sintéticos**; clave AES solo de prueba. No sustituyen una auditoría de seguridad.

| Clase | Tipo | Cobertura |
|---|---|---|
| `InvitationLinkBuilderTest` (51) | Unitaria | §31: enlace exacto, base y ruta, token intacto, alfabeto completo, token nulo/cerrado/mal formado (incluidos `#`, `&`, `%`, `+`, `/`), UUID nulo, URLs relativas, esquemas, credenciales, consulta, fragmento, rutas `..`, hosts internos, HTTP solo en loopback, API sin host, sin `tokenHash` ni datos extra, `toString` redactado, errores sin datos. |
| `NotificationTemplateEngineTest` (26) | Unitaria | §32: HTML, texto, versión, idioma y fallback, recurso ausente (y verificación de arranque), versión y clave inválidas, variables exactas, Unicode/acentos, escapado, path traversal, URLs y `file:` como clave, motores que no resuelven fuera de su formato/raíz, determinismo, sin dependencias de correo. |
| `TemplateSecurityTest` (36) | Unitaria | §33 TC-01…TC-07: `<script>`, elementos, atributos, `href` escapado, esquemas inseguros, traversal, CRLF/NEL/U+2028/bidi en el asunto, `RenderedEmail`/datos sin contenido en `toString` ni en JSON. |
| `CompanyInvitationEmailRendererTest` (19) | Unitaria, `Clock.fixed`, cifrado real | §34 1-30: asunto, destinatario, empresa, rol, fecha original, HTML y texto con el mismo enlace, token original (hash), versión, locale y fallback, expiración (incluido el instante exacto y −1 µs), CANCELLED/SENT/FAILED/EXPIRED, `claimId`, sin payload, tipo/canal, clave/versión/traversal, snapshot incoherente o con duplicados, descifrado (reintentable y no), fallo de enlace, de HTML y de texto, roles no invitables, sin efectos (solo `findById`), token y enlace cerrados, logs y métricas sin datos sensibles, caracteres especiales. |
| `CompanyInvitationRenderingIntegrationTest` (5) | PostgreSQL 17 + Kafka (Testcontainers), contexto completo | §35 TC-01 (desde Notification DB, sin cambios de estado ni contenido persistido), TC-02 (evento serializado como Company Service → Kafka → Inbox → render), TC-03 (duplicado), TC-04 (expirada al llegar y al renderizar: sin descifrar, enlace ni plantillas), TC-05 (caracteres), cableado Spring. `JavaMailSender` sin interacciones. |

TC-02 con Company Service **en ejecución** se cubre hasta la persistencia con `CompanyToNotificationE2ETest`
(company-service); el renderizado no tiene endpoint, por lo que no puede dispararse desde ese E2E. TC-06 (JAR e
imagen) se verificó con los comandos de §13, no con una prueba automatizada del repositorio.

## 15. Previsualización

[`previews/company-invitation-v1-es/email.html`](previews/company-invitation-v1-es/email.html) y
[`email.txt`](previews/company-invitation-v1-es/email.txt), generados **desde el JAR** con datos ficticios
(`Comercial del Caribe SRL`, `demo@example.com`, `Contador`, `https://app.example.com/invitations/accept#demo`). No
contienen tokens, claves ni datos reales. No hay endpoint de preview. Para regenerarlos, renderizar con
`NotificationTemplateEngine` y los mismos datos ficticios.

## 16. Integración con `EmailSender`

`EmailSender`/`SmtpEmailSender` ya existen ([notification-email-delivery.md](notification-email-delivery.md)) y construyen
el MIME descrito abajo; falta el worker que los use. Renderizar no es entregar. El futuro worker deberá: reclamar la notificación (lease + `claimId`), `load` +
`registry.render(data, claimId)`, volver a comprobar la vigencia justo antes de enviar, construir el MIME
`multipart/alternative` (texto + HTML) con From/nombre de `notification.mail.*` y el asunto ya validado, enviar sin
transacción abierta, descartar el `RenderedEmail` y cerrar con `UPDATE … WHERE claim_id = :claimId`
(`SENT`/reintento/`FAILED`, `last_error_code` = `RenderingFailure` o error SMTP) y `clearProtectedData`.
`retryable()` distingue fallos operativos (clave no provisionada) de deterministas.

## 17. Pendiente antes de producción y riesgos

- Pruebas de compatibilidad en clientes reales (Gmail, Outlook escritorio/web, Apple Mail, móviles) y revisión de
  accesibilidad y modo oscuro.
- Identidad visual oficial (logotipo, colores) cuando exista; hoy la paleta es la propuesta y la marca es tipográfica.
- Frontend con los requisitos de §4 y endpoint de aceptación autenticado (Company Service).
- Elegir proveedor SMTP con TLS, sin reescritura/seguimiento de enlaces, retención conocida; SPF/DKIM/DMARC.
- Política sobre nombres de empresa con forma de URL (autolinkado de clientes) en Company Service.
- Los `String` con el enlace y los cuerpos renderizados viven en el heap hasta el GC: volcados de heap protegidos o
  deshabilitados y vida mínima del `RenderedEmail`.
