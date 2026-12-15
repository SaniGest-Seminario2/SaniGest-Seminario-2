# Notification Service: descifrado seguro de tokens de invitación

> **Alcance.** Esta etapa añade a Notification Service la capacidad **interna** de recuperar en memoria el token
> original de una invitación a partir del material cifrado que publicó Company Service. **No** genera enlaces, no
> usa plantillas, **no envía correos**, no acepta invitaciones, no crea membresías y no expone endpoints. El
> consumidor Kafka **no** descifra: sigue persistiendo solo el material protegido.

Documentos relacionados: [company-outbox.md](company-outbox.md) (cifrado en el productor),
[company-invitations.md](company-invitations.md) (token y hash), [notification-inbox.md](notification-inbox.md)
(consumo y `protected_data`), [notification-service.md](notification-service.md).

## 1. Responsabilidades

| Company Service | Notification Service |
|---|---|
| Genera el token (32 bytes aleatorios, Base64 URL-safe sin relleno). | Recibe el evento y persiste el material cifrado **sin modificarlo**. |
| Persiste **solo** su hash SHA-256 en `company_invitations`. | Resuelve la clave autorizada por `keyId`. |
| Cifra el token con la clave **activa** y lo guarda en el Outbox. | Recupera el token **temporalmente** en memoria para la futura entrega. |
| Publica `company.invitation.created` v1. | No genera, modifica ni valida contra el hash; no accede a Company DB ni a User Service. |

La comprobación definitiva del token contra `token_hash` ocurrirá en Company Service, en el futuro caso de uso
**AcceptInvitation**, autenticado y explícito.

## 2. Ubicación de la infraestructura criptográfica

No se creó `libraries/crypto`. El cifrado ya estaba en una librería compartida adecuada:
**`libraries/company-event-contract`** (Java puro: sin Spring, JPA, Kafka en tiempo de ejecución, gRPC ni lógica de
servicios). Es el contrato que comparten productor y consumidor, y el formato cifrado forma parte de ese contrato.

Cambios en la librería (todos **aditivos**; el formato no cambia):

| Elemento | Cambio |
|---|---|
| `InvitationTokenCipher.decryptToBytes` | Nuevo. Devuelve los bytes del token (cuya propiedad pasa al llamador) en lugar de un `String` inmutable. `decrypt` delega en él. |
| `InvitationTokenCipher.requireWellFormed` | Nuevo. Valida la estructura sin clave, para no confundir material roto con un problema de clave. |
| `InvitationTokenCryptoException.Reason` | Nuevo. Clasifica el fallo (`AUTHENTICATION_FAILED`, `INVALID_NONCE`, …). Se conservan los constructores anteriores. |
| `InvitationTokenFormat` | Nuevo. Formato del token en claro del generador (43 caracteres, 32 bytes, Base64 URL-safe **canónico**). |
| Base64 canónico al descifrar | El descifrado exige el Base64 exacto que emite `encrypt` (con relleno, sin espacios ni alfabeto URL). Company Service siempre lo produce y el consumidor ya lo exigía en `EventValidator`: no afecta a eventos legítimos. |

`libraries/security` no se tocó: arrastra Spring Security y gRPC, que no hacen falta para cifrar.

## 3. Contrato criptográfico efectivo (v1, sin cambios)

| Aspecto | Valor |
|---|---|
| `algorithm` | `AES-256-GCM` (lista fija; el evento no puede elegir otro) |
| Transformación JDK | `AES/GCM/NoPadding`, proveedor estándar de Java 21 |
| Clave | 32 bytes (256 bits), algoritmo `AES` |
| Nonce | 12 bytes (96 bits), `SecureRandom`, nuevo en cada cifrado |
| Tag | 128 bits, **añadido al final** del `ciphertext` por el JDK |
| `nonce`, `ciphertext` | Base64 **estándar** (RFC 4648 §4) **con relleno** |
| Texto plano | Bytes UTF-8 del token (ASCII en la práctica) |
| Token en claro | 43 caracteres `[A-Za-z0-9_-]`, Base64 URL-safe **sin relleno** de 32 bytes, forma canónica |
| Versión | La etiqueta AAD `sanigest:company.invitation.token:aad:v1` y `protected_data.format = company-invitation-token.v1` |

### AAD canónico v1 (`InvitationEncryptionContext.toAad()`)

Cada campo se codifica como **longitud (int de 4 bytes big-endian) + bytes UTF-8**, sin separadores, en este orden:

1. Etiqueta `sanigest:company.invitation.token:aad:v1`.
2. `eventId`: UUID en minúsculas, 36 caracteres (`UUID.toString()`).
3. `invitationId`: ídem.
4. `companyId`: decimal sin ceros a la izquierda.
5. `recipientEmail`: **tal como viaja en el evento** (Company Service ya lo normalizó).
6. `eventType`: `company.invitation.created`.
7. `eventVersion`: decimal (`1`).
8. `role`: nombre del rol (`CASHIER`, …).
9. `expiresAt`: `DateTimeFormatter.ISO_INSTANT`, UTC, **con su precisión original** (hasta nanosegundos).

No hay campos opcionales: todos son obligatorios (`requireNonNull`). `occurredAt`, `companyName` e `invitedBy` **no**
están autenticados en el AAD.

### Vector conocido

`InvitationTokenDecryptionContractTest` (librería) e `InvitationTokenDecryptionServiceTest` (servicio) usan un vector
generado **fuera** de `InvitationTokenCipher`, solo con `javax.crypto` y una codificación AAD independiente. Claves y
tokens del vector son **solo de prueba**. Si cambiara el orden, la codificación, el Base64 o la posición del tag, la
prueba fallaría aunque cifrar y descifrar con la misma implementación siguiera funcionando.

## 4. Componentes (Notification Service)

```
com.sanigest.notification
├── config/
│   ├── InvitationDecryptionProperties      notification.invitation.decryption.* (claves por entorno)
│   └── InvitationDecryptionConfiguration   proveedor + indicador de salud "invitationDecryption"
└── security/
    ├── DecryptionKeyProvider               interfaz: SecretKey resolveDecryptionKey(keyId)
    ├── ConfiguredDecryptionKeyProvider     claves desde configuración (DISABLED / AVAILABLE / MISCONFIGURED)
    ├── InvitationTokenDecryptionService    estructura → clave → AES-GCM con AAD → formato del token
    ├── DecryptedInvitationToken            secreto en memoria, AutoCloseable, sin toString/serialización
    ├── NotificationSecretResolver          carga + elegibilidad + consistencia + descifrado
    ├── DecryptionFailure                   motivos acotados (categoría y si es reintentable)
    ├── InvitationDecryptionException       excepción interna, mensaje fijo, sin causa ni stack trace
    └── InvitationDecryptionMetrics         Micrometer, etiquetas de baja cardinalidad
```

```
                ┌──────────────────────────── company-event-contract ───────────────────────────┐
                │ InvitationTokenCipher · InvitationEncryptionContext · EncryptedInvitationToken │
                │ InvitationTokenFormat · InvitationTokenCryptoException                         │
                └──────────────▲──────────────────────────────────────────────▲──────────────────┘
                               │ encrypt                                      │ requireWellFormed / decryptToBytes
  ┌──────── Company Service ───┴──────┐                    ┌──────── Notification Service ─┴─────────────────────┐
  │ InvitationTokenGenerator          │   Outbox → Kafka   │ EventValidator → CompanyInvitationEventHandler      │
  │ InvitationTokenEncryptionService  │ ─────────────────► │   (persiste protected_data, NO descifra)            │
  │ ConfiguredInvitationEncryptionKey │                    │ NotificationSecretResolver                          │
  │   Provider (clave activa)         │                    │   └► InvitationTokenDecryptionService               │
  └───────────────────────────────────┘                    │        └► DecryptionKeyProvider (por keyId)         │
                                                           └─────────────────────────────────────────────────────┘
```

No hay dependencia Maven de Notification Service hacia Company Service ni al revés.

## 5. Resolución de claves por `keyId`

`DecryptionKeyProvider.resolveDecryptionKey(keyId)`:

- `keyId` validado con `[A-Za-z0-9._-]{1,64}` (el mismo formato que exige Company Service). Es un identificador
  opaco: nunca se interpreta como ruta, URL ni nombre de archivo.
- Solo devuelve una clave configurada **explícitamente** para ese `keyId`. Nunca otra clave como alternativa, nunca una
  clave generada, nunca prueba varias claves. Una prueba (TC-05) configura el material correcto bajo **otro** `keyId` y
  verifica que no se usa.
- Errores: `INVALID_KEY_ID`, `DECRYPTION_KEY_NOT_FOUND` (reintentable: puede provisionarse) y
  `KEY_PROVIDER_UNAVAILABLE` (deshabilitado o mal configurado).
- Algoritmo y tamaño: el proveedor solo construye claves `AES` de 32 bytes; además `InvitationTokenCipher` rechaza
  cualquier clave de otro algoritmo o tamaño (`INVALID_DECRYPTION_KEY`), así que un proveedor futuro tampoco puede
  colar una clave incorrecta.

### Configuración (`config-data/notification-service.yml`)

| Propiedad | Por defecto | Variable |
|---|---|---|
| `notification.invitation.decryption.enabled` | `false` (`true` en `compose.yml`) | `NOTIFICATION_INVITATION_DECRYPTION_ENABLED` |
| `notification.invitation.decryption.key-id` | vacío | `INVITATION_ENCRYPTION_KEY_ID` (mismo nombre que Company Service) |
| `notification.invitation.decryption.key` | vacío | `INVITATION_ENCRYPTION_KEY` (mismo nombre que Company Service) |
| `notification.invitation.decryption.previous-keys` | vacío | `INVITATION_DECRYPTION_PREVIOUS_KEYS` = `keyId:base64[,keyId:base64]` (máx. 10) |

Algoritmo, nonce, tag y longitud de clave **no son configurables**: los fija el contrato compartido, así productor y
consumidor no pueden divergir.

Las claves llegan **solo** por variables de entorno (el mecanismo actual del proyecto) o, cuando se adopte, por un
`configtree` de secretos montados (`spring.config.import=configtree:/run/secrets/`), sin cambiar el código. No hay
claves en `application.yml`, `config-data`, Dockerfiles, `.env.example`, Git, documentación ni logs. No hay clave por
defecto y nunca se genera una al arrancar.

### Configuración inválida: readiness degradada, sin reinicios

| Estado | Cuándo | Efecto |
|---|---|---|
| `DISABLED` | `enabled=false` | No se leen claves. Indicador `invitationDecryption` = `UNKNOWN` (no altera la readiness). |
| `AVAILABLE` | claves válidas | Indicador `UP`. Log: `keyIds=[…]` (los `keyId` no son secretos). |
| `MISCONFIGURED` | habilitado y clave ausente, no Base64, ≠ 32 bytes, `keyId` inválido o duplicado, `previous-keys` mal formado | **No se carga ninguna clave** (tampoco las válidas). El servicio arranca, el consumidor Kafka y el Inbox siguen persistiendo eventos, el motivo se registra **una vez** sin valores, el indicador queda `DOWN` y con él la readiness. La liveness no lo incluye: no hay reinicios en bucle. Cada intento de descifrado falla con `KEY_PROVIDER_UNAVAILABLE`. |

Disponibilidades separadas: PostgreSQL (`db` en readiness), Kafka (el consumidor reintenta en su hilo), descifrado
(`invitationDecryption` en readiness) y, en el futuro, SMTP.

## 6. Rotación de claves

```
t0  Company: activa v1                      Notification: key=v1
t1  Provisionar v2 en Notification PRIMERO  Notification: key=v2, previous-keys=invitation-key-v1:<v1>
t2  Company: activa v2 (eventos nuevos → keyId v2)
t3  Retirar v1 cuando se cumplan TODAS las condiciones de retirada
```

- **Agregar una clave:** generar 32 bytes aleatorios (`openssl rand -base64 32`) con un `keyId` nuevo y **nunca
  reutilizado** (`invitation-key-v2`). Cargarla primero en Notification Service (como clave actual o en
  `previous-keys`) y después activarla en Company Service. Así ningún evento nuevo llega antes que su clave.
- **Clave activa de cifrado:** es la de Company Service (`INVITATION_ENCRYPTION_KEY_ID`). En Notification Service,
  `key-id`/`key` reflejan esa misma clave y `previous-keys` las anteriores.
- **Conservar claves anteriores:** mantenerlas en `INVITATION_DECRYPTION_PREVIOUS_KEYS`. Cada evento se descifra
  **solo** con la clave de su `keyId`. Nunca se vuelven a cifrar eventos publicados ni se generan nonces nuevos.
- **Cuándo retirar una clave anterior** (todas las condiciones):
  1. No quedan filas `PENDING` en `outbox_events` de Company DB cifradas con ese `keyId`
     (`payload::jsonb->'protectedToken'->>'keyId'`).
  2. Ha pasado la **retención del topic** Kafka desde el último evento publicado con ella (un grupo nuevo con
     `earliest` relee lo retenido).
  3. No quedan notificaciones `PENDING`/`PROCESSING` con `protected_data->'token'->>'keyId'` igual a esa clave.
  4. Ha vencido la **vigencia máxima de las invitaciones** (TTL, 48 h por defecto) emitidas con ella, más el margen de
     los **reintentos de entrega** futuros.
  5. Se ha decidido qué pasa con los **backups**: restaurar uno anterior volvería a traer material cifrado con la clave
     retirada.
- **Eventos pendientes con una clave ya retirada:** fallan con `DECRYPTION_KEY_NOT_FOUND` (reintentable). Ninguno se
  borra ni se vuelve a cifrar automáticamente. Se puede restaurar temporalmente la clave si sigue siendo de confianza o,
  si no, dejar que expiren y que Company Service reemita la invitación (la reemisión no se implementa en esta etapa).
- **Clave comprometida:** (1) activar una clave nueva en Company Service y Notification Service; (2) **no** mantener la
  comprometida en `previous-keys`; (3) tratar como no confiables las invitaciones emitidas con ella: revocarlas y
  reemitirlas en Company Service (casos de uso futuros); (4) revisar el acceso a `.env`, contenedores, backups y logs;
  (5) recordar que el ciphertext retenido en Kafka y en las bases sigue siendo descifrable para quien tenga esa clave.
  Comprometer la clave no revela tokens ya **aceptados**, porque la aceptación valida contra el hash y el estado reales.

## 7. Evolución hacia producción

El proveedor local con una **clave simétrica compartida** **no** es, por sí solo, una estrategia de gestión de claves
para producción:

- Una clave AES compartida **no permite** separar criptográficamente los permisos de cifrar y descifrar: quien puede
  descifrar puede cifrar y viceversa. Esa separación solo la impone un sistema externo de autorización.
- Evolución prevista: **envelope encryption** con AWS KMS (o Vault Transit): una clave de datos por mensaje o periodo,
  envuelta por una KEK en el KMS, con políticas IAM distintas (`kms:Encrypt`/`GenerateDataKey` solo para Company Service,
  `kms:Decrypt` solo para Notification Service), auditoría y rotación gestionada. AWS Secrets Manager o Vault KV serían
  alternativas intermedias para distribuir las claves.
- `DecryptionKeyProvider` es el punto de extensión. Ya está preparado para que la resolución remota ocurra **fuera** de
  cualquier transacción PostgreSQL (ver §9).
- Las claves solo llegan a Company Service y Notification Service. Gateway, User Service, el frontend y otros
  consumidores Kafka no las reciben.

Ninguna de estas integraciones se implementa en esta etapa.

## 8. Reconstrucción del AAD

El AAD **no** se reconstruye con una concatenación propia: se usa `InvitationEncryptionContext.toAad()`, el mismo
código que usa el productor. Los valores salen **solo** del bloque `aad` de `protected_data`, que el consumidor guardó
desde el evento Kafka original:

```json
{"format":"company-invitation-token.v1",
 "token":{"algorithm":"AES-256-GCM","keyId":"…","nonce":"…","ciphertext":"…"},
 "aad":{"version":"v1","eventId":"…","invitationId":"…","companyId":42,"recipientEmail":"…",
        "eventType":"company.invitation.created","eventVersion":1,"role":"CASHIER","expiresAt":"…"}}
```

- La lectura es estricta: cada valor debe estar en su forma exacta (UUID canónico, `expiresAt` idéntico a su formato
  `ISO_INSTANT`, números enteros). PostgreSQL `jsonb` reordena las claves, pero conserva los valores, y la lectura es
  por árbol: no le afecta. Si falta algo o tiene otra forma: `INCOMPATIBLE_PROTECTED_PAYLOAD`. **Nunca se completa ni
  se corrige un dato.**
- Nunca se usan valores posteriores ni de otros servicios: ni el nombre actual de la empresa, ni el correo actual, ni
  la fecha de recepción en lugar de `occurredAt`, ni una nueva `expiresAt`, ni `notificationId` en lugar de `eventId`.
- `Notification.expiresAt` está truncado a microsegundos (precisión de PostgreSQL), pero el AAD usa el `expiresAt`
  original del bloque `aad`. Una prueba cubre segundos, milisegundos, microsegundos y nanosegundos (TC-07).
- **Eventos históricos:** todos los `NotificationPayload` creados hasta ahora ya tienen el formato v1 completo (el
  handler lo escribe desde su creación). Un payload sin la información necesaria se clasifica como
  `INCOMPATIBLE_PROTECTED_PAYLOAD` (no reintentable) y se conserva, sin borrarse, para una futura política de
  recuperación.

## 9. `NotificationSecretResolver`: elegibilidad, consistencia y transacción

```
resolveInvitationToken(notificationId, claimId)
  │
  ├─ TX solo lectura (timeout 5 s): findById(Notification) + findById(NotificationPayload)
  │      └─ copia a Snapshot inmutable (sin entidades ni proxies Hibernate) ─ fin de TX
  ├─ Elegibilidad: tipo COMPANY_INVITATION, canal EMAIL, estado, source_service, now < expiresAt (Clock)
  ├─ Payload: existe, mismo notification_id, payload_version 1, protected_data presente
  ├─ Lectura estricta de protected_data → EncryptedInvitationToken + InvitationEncryptionContext
  ├─ Consistencia Notification ↔ aad ↔ template_data
  └─ InvitationTokenDecryptionService.decrypt  (resolución de clave SIN transacción abierta)
         └─ DecryptedInvitationToken (el llamador lo cierra)
```

**Estados que permiten acceder al secreto:**

| Estado | ¿Descifra? |
|---|---|
| `PENDING` | Sí, sin `claimId`. |
| `PROCESSING` | Solo si el llamador presenta el **mismo `claimId`** del lease (el futuro worker). |
| `SENT`, `CANCELLED`, `EXPIRED` | No (procesamiento normal). |
| `FAILED` | No. Recuperarlo exigirá una política autorizada futura. |

Conocer un `notificationId` no autoriza nada: cada llamada vuelve a validarlo todo. No hay API genérica para descifrar
payloads aportados por clientes.

**Vigencia:** se rechaza si `now >= expiresAt` (`INVITATION_EXPIRED`), con el `Clock` del servicio. La vigencia local
**no** puede saber si Company Service revocó la invitación después de emitir el evento: la aceptación futura siempre
debe validar el estado real de `CompanyInvitation`.

**Consistencia** (cualquier discrepancia → `PAYLOAD_INTEGRITY_CONFLICT`; no se descifra, no se modifica nada):

| Notification | Debe coincidir con |
|---|---|
| `sourceEventId` | `aad.eventId` |
| `referenceId` | `aad.invitationId` |
| `companyId` | `aad.companyId` |
| `recipient` (normalizado) | `RecipientPolicy.normalize(aad.recipientEmail)` |
| `expiresAt` | `aad.expiresAt` truncado a µs |
| `sourceService` | `company-service` |
| `template_data` (`invitationId`, `companyId`, `recipientEmail`, `role`, `expiresAt`) | los mismos valores de `aad` (el futuro correo se renderiza con `template_data`; no debe hablar de otra invitación) |

Así no se puede trasplantar el material cifrado de otra notificación, destinatario o empresa: o falla la
consistencia, o, si se falsifican a la vez el `aad` y la plantilla, falla el tag GCM (pruebas TC-06 y tc17).

## 10. Descifrado AES-GCM (`InvitationTokenDecryptionService`)

1. `protectedToken`/contexto obligatorios; contexto de `company.invitation.created` v1 (si no, `INVALID_ENCRYPTION_CONTEXT`).
2. `InvitationTokenCipher.requireWellFormed`: algoritmo de la lista fija, nonce de 12 bytes y ciphertext de 17 a 1040
   bytes en Base64 canónico. Se comprueba **antes** de resolver la clave.
3. `DecryptionKeyProvider.resolveDecryptionKey(keyId)`.
4. `Cipher.getInstance("AES/GCM/NoPadding")` **nuevo en cada llamada** (sin instancias compartidas entre hilos),
   `GCMParameterSpec(128, nonce)`, `updateAAD(aad)`, `doFinal`. `doFinal` verifica el tag antes de devolver nada:
   ante `AEADBadTagException` no hay texto plano parcial (`INVALID_AUTHENTICATION_TAG`). No se reintenta con otra clave,
   sin AAD ni con otro algoritmo.
5. `InvitationTokenFormat.isWellFormed(bytes)`: exactamente 43 caracteres del alfabeto URL-safe, que decodifican a 32
   bytes en forma canónica. **No se normaliza** (ni minúsculas, ni recortes, ni relleno). Si falla, se sobrescriben
   los bytes y se lanza `INVALID_DECRYPTED_TOKEN`.

No accede a base de datos, no llama a servicios, no publica eventos, no envía correos y no registra logs.

## 11. Protección del secreto en memoria (`DecryptedInvitationToken`)

- Un único `byte[]` con los bytes ASCII del token, recibido directamente de `doFinal` (sin copias intermedias).
- Acceso controlado: `withToken(Function<CharSequence, R>)` entrega una vista de solo lectura que **deja de funcionar
  al volver del callback**. La vista no crea `String`: su `toString()` devuelve `[REDACTED]` y `subSequence` no está
  soportado; para componer texto se usa `StringBuilder.append(CharSequence)`.
- `close()` (try-with-resources) sobrescribe el arreglo con ceros; después, cualquier acceso lanza `IllegalStateException`.
- `toString()` = `DecryptedInvitationToken[REDACTED]`. No es `record`, ni `Serializable`, ni entidad JPA. No tiene
  getters de JavaBean (Jackson no encuentra propiedades). No debe devolverse por REST ni gRPC. No es seguro entre hilos.

**Limitaciones (no se promete borrado absoluto):**

- El **GC** puede haber copiado o movido el arreglo antes de sobrescribirlo.
- El proveedor criptográfico del JDK usa **buffers internos** que esta clase no controla.
- Un **`String`** que el llamador construya a partir de la vista es inmutable y no se puede borrar. La URL futura será
  un `String`.
- Un **volcado de heap** o de memoria del proceso tomado mientras el token vive lo contiene.
- `SecretKeySpec` tampoco puede destruirse (`destroy()` no está soportado): las claves viven en memoria mientras viva
  el proceso.
- La **serialización** no está soportada a propósito.

El objetivo es reducir el tiempo de vida y el número de copias.

## 12. Clasificación de errores

`InvitationDecryptionException` lleva un `DecryptionFailure`. El mensaje es fijo por motivo, sin causa ni stack trace.
No se expone por ningún endpoint ni se toca el `ErrorMapper` público.

| Motivo | Categoría | Reintentable |
|---|---|---|
| `DECRYPTION_KEY_NOT_FOUND`, `INVALID_DECRYPTION_KEY`, `KEY_PROVIDER_UNAVAILABLE`, `CRYPTO_PROVIDER_FAILURE` | KEY_MANAGEMENT | **Sí**: corrección operativa (provisionar la clave, corregir la configuración). Queda para una futura política de recuperación; no implica reintentar de inmediato. |
| `INVALID_NONCE`, `INVALID_CIPHERTEXT`, `INVALID_AUTHENTICATION_TAG`, `PAYLOAD_INTEGRITY_CONFLICT`, `INVALID_DECRYPTED_TOKEN` | INTEGRITY | No. |
| `INVALID_PROTECTED_TOKEN`, `UNSUPPORTED_ENCRYPTION_ALGORITHM`, `INVALID_KEY_ID`, `INVALID_ENCRYPTION_CONTEXT`, `INCOMPATIBLE_PROTECTED_PAYLOAD` | CONTRACT | No. |
| `NOTIFICATION_NOT_FOUND`, `NOTIFICATION_NOT_ELIGIBLE`, `PROTECTED_DATA_MISSING`, `INVITATION_EXPIRED` | ELIGIBILITY | No. |

La política de reintentos SMTP no se modifica (no existe todavía).

## 13. Logs y métricas

- **Logs** (`NotificationSecretResolver`, `WARN` en fallo y `DEBUG` en éxito): `notificationId`, `eventId`,
  `invitationId`, `reason` y `retryable`. Nunca token, hash, clave, ciphertext, nonce, AAD, correo, enlace ni payload.
  Sin MDC. Al arrancar se registra el estado del proveedor una vez (con `keyId`s, sin material).
- **Métricas** (Micrometer):
  - `sanigest.notification.decryption.success`
  - `sanigest.notification.decryption.failure{reason,category}`: los fallos de clave (`category=KEY_MANAGEMENT`) y de
    integridad (`category=INTEGRITY`) se distinguen por etiqueta, sin contadores adicionales.
  - `sanigest.notification.decryption.duration{result}`

  No se usan como etiqueta el token, el correo, el ciphertext, el `keyId` ni los identificadores.
- Actuator solo expone `health` e `info`, con `show-details: never`. No hay endpoints de descifrado.

## 14. Diagrama de secuencia criptográfica

```
Company Service                         Kafka            Notification Service
───────────────                         ─────            ────────────────────
generate() → raw (43 car.), sha256 → token_hash (BD)
ctx = forCreatedEvent(eventId, data)
nonce ← SecureRandom(12)
ct‖tag = AES-GCM(K[v1], nonce, aad=ctx.toAad(), raw)
Outbox: {…, protectedToken{AES-256-GCM, v1, b64(nonce), b64(ct‖tag)}}
OutboxPublisher ───────────────────────► topic ─────────► EventValidator (estructura, Base64 canónico)
                                                          Handler: Notification PENDING +
                                                                   protected_data {token, aad}   ← NO descifra
                                                          … (futuro worker) …
                                                          Resolver: TX lectura → Snapshot
                                                                    elegibilidad + consistencia
                                                          ctx' = InvitationEncryptionContext(aad)
                                                          K = keys.resolve(keyId="v1")
                                                          raw' = AES-GCM⁻¹(K, nonce, aad=ctx'.toAad(), ct‖tag)
                                                                 └─ tag inválido → INVALID_AUTHENTICATION_TAG
                                                          InvitationTokenFormat(raw') → DecryptedInvitationToken
(futuro) AcceptInvitation: sha256(raw') == token_hash  ∧  estado real de CompanyInvitation
```

## 15. Generación del enlace

> Implementada después en `InvitationLinkBuilder`; ver [notification-email-rendering.md §4](notification-email-rendering.md#4-enlace-de-invitación).
> Las pautas siguientes se mantuvieron.

- La URL base vendrá de configuración controlada por el sistema (p. ej. `https://app.sanigest.example/invitations/accept`),
  **nunca** del evento. `companyName`, el correo u otros datos no pueden controlar el host.
- El enlace solo llevará el token. Nunca claves, `tokenHash`, JWT, contraseñas ni datos administrativos.
- Habrá que reducir la exposición del token en *access logs*, proxies inversos, cabecera `Referer`
  (`Referrer-Policy: no-referrer`), historial del navegador y analítica. Por ejemplo, con el token en el fragmento
  (`#token=…`), que no se envía al servidor, y un intercambio posterior por POST.
- Abrir el enlace (GET) **no** acepta la invitación. La aceptación será un caso de uso autenticado y explícito que
  valide el token contra su hash, la identidad, el correo verificado del destinatario y el estado real de la invitación.

## 16. Pruebas

Claves y tokens **sintéticos**; ninguna prueba depende de claves locales del desarrollador. Estas pruebas no
constituyen una auditoría criptográfica.

| Clase | Tipo | Cobertura |
|---|---|---|
| `InvitationTokenDecryptionContractTest` (7, librería) | Unitaria | Vector conocido independiente; el productor reproduce el vector; motivos de fallo; tag/cuerpo/nonce/truncado; Base64 no canónico; 200 descifrados concurrentes; formato del token. |
| `InvitationTokenCipherTest` (10, librería) | Unitaria | Regresión del cifrado existente (sin cambios). |
| `DecryptionKeyProviderTest` (9) | Unitaria | §29: resolución por `keyId`, claves anteriores, `keyId` nulo/vacío/rutas/URL, desconocido sin alternativa ni generación, Base64 inválido, longitudes, configuración inválida (incluidas `previous-keys` mal formadas y duplicadas), deshabilitado, sin material en `toString` ni en errores. |
| `InvitationTokenDecryptionServiceTest` (14) | Unitaria | §30 y §31: vector conocido; clave, nonce, cuerpo, **cada byte** del tag, truncado y extendido; algoritmos no soportados; estructura antes de la clave; `keyId` desconocido; formato del token recuperado; claves de otro algoritmo; 200 operaciones concurrentes con manipulaciones; cada campo del AAD (incluidos +1 ns y el truncado a µs); intercambio entre invitaciones, destinatarios y empresas; métricas por motivo. |
| `DecryptedInvitationTokenTest` (7) | Unitaria | §33: `toString`, vista acotada al callback, `close` a ceros, sin getters/`Serializable`/constructor público, JSON sin token, errores sin token. |
| `NotificationSecretResolverTest` (16) | Unitaria, `Clock.fixed` | §32: caso válido y hash; contexto idéntico al del productor; cada discrepancia de metadatos; correo canónico; sin payload / `protected_data` borrado; tipo y canal; expiración exacta; estados terminales; `PROCESSING` con `claimId`; payload ajeno; material incompatible; clave no disponible; falsificación consistente rechazada por GCM; solo lecturas (sin guardar, sin SMTP, sin dependencias de otros servicios); logs solo con identificadores. |
| `InvitationDecryptionConfigurationTest` (3) | Contexto mínimo | Disponible `UP`; configuración inválida → arranca, `DOWN`, un solo log sin valor; deshabilitado `UNKNOWN`. |
| `InvitationCryptoInteroperabilityTest` (6) | Contrato productor → consumidor | §34 TC-01, TC-02, TC-04 a TC-08 a través del JSON real, `EventValidator` y el handler. |
| `InvitationDecryptionKafkaIntegrationTest` (6) | Kafka + PostgreSQL 17 (Testcontainers) | §34 TC-03 y §35 TC-01 a TC-05; indicador `UP`; `JavaMailSender` sin interacciones; el token nunca aparece en ninguna tabla. TC-05 es un reinicio **simulado** del componente (proveedor y resolver nuevos desde la misma configuración, sobre la misma base), no del proceso. |
| Company Service: `InvitationTokenEncryptionServiceTest` (+2), `InvitationTokenGeneratorTest` (+1) | Unitaria | Salida del servicio real → JSON → `decryptToBytes` + formato → coincide con `tokenHash`; rotación v1→v2; el generador cumple `InvitationTokenFormat`. |
| Company Service: `CompanyToNotificationE2ETest` | E2E (imagen Docker real de Notification Service) | Ahora arranca Notification Service con el descifrado habilitado y la misma clave de prueba: la readiness (que incluye `invitationDecryption`) debe estar `UP`, y los logs no contienen la clave. |

## 17. Requisitos de seguridad antes de producción

- Gestor de secretos / KMS con envelope encryption, permisos separados, auditoría y rotación (§7). Mientras tanto,
  secretos montados (`configtree`) en lugar de variables de entorno.
- Procedimiento documentado y probado de rotación y retirada (§6), incluida la consulta de `keyId`s vivos en Outbox,
  Kafka y Notification DB.
- Alertas sobre `sanigest.notification.decryption.failure{category=INTEGRITY}` (posible manipulación) y readiness
  `DOWN` por `invitationDecryption`.
- Volcados de heap deshabilitados o protegidos en producción; acceso restringido a los contenedores.
- Retención de `protected_data`: llamar a `clearProtectedData` cuando la entrega termine (futuro worker).
- Revisar la política de logs de proxies y del frontend antes de generar enlaces (§15).
