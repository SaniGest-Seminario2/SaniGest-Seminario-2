# Autenticación y validación de tokens

Keycloak autentica y emite los JWT; ningún servicio de SaniGest gestiona contraseñas, sesiones ni refresh tokens. Este documento describe qué se valida, dónde, y cómo operar el realm.

## Flujo

```plantuml
@startuml
actor Usuario
participant "Frontend\n(cliente público, PKCE S256)" as FE
participant Keycloak as KC
participant Gateway as GW
participant "Company / User\nService" as SVC

Usuario -> FE : abre la app
FE -> KC : Authorization Code + PKCE
KC --> FE : access token (15 min, aud=sanigest-api)\n+ refresh token (rotativo)
FE -> GW : Authorization: Bearer <access>
GW -> GW : valida firma RS256, iss, exp/nbf,\naud, typ=Bearer, sub
GW -> SVC : gRPC + mismo header Authorization\n+ x-correlation-id
SVC -> SVC : vuelve a validar el JWT\n(GrpcAuthenticationInterceptor)
SVC --> GW : respuesta / Status
GW --> FE : ApiResponse
@enduml
```

## Qué se valida

La misma regla se aplica en el Gateway (WebFlux, `GatewaySecurityConfig`) y en cada servicio (HTTP con `SecurityConfig` y gRPC con `GrpcAuthenticationInterceptor`), porque los decodificadores de Spring Boot incorporan cualquier bean `OAuth2TokenValidator<Jwt>`: el bean `AccessTokenValidator` de la library `security` (`JwtValidationConfig`).

| Comprobación | Valor | Motivo |
|---|---|---|
| Firma | Solo `RS256` (`jws-algorithms`), claves del JWKS del realm | Rechaza `none`, HS256 y confusión de algoritmos |
| `iss` | `KEYCLOAK_ISSUER_URI` | Solo tokens de este realm |
| `exp`, `nbf` | Con la tolerancia por defecto de Spring | — |
| `aud` | Contiene `sanigest-api` (`sanigest.security.jwt.audience`, `SANIGEST_API_AUDIENCE`) | Un token emitido para otra aplicación del mismo realm (p. ej. `account`) no sirve contra la API |
| `typ` | `Bearer` | Rechaza ID tokens (`typ=ID`) y refresh tokens (`typ=Refresh`) presentados como access token |
| `sub` | No vacío | Identidad mínima; el UUID de negocio lo resuelve User Service con `(iss, sub)` |

Un fallo responde 401 con `WWW-Authenticate: Bearer error="invalid_token"` y `ApiResponse.error("Se requiere autenticación")`. Los mensajes nunca incluyen valores de claims.

Además:

- **Sin estado**: `SessionCreationPolicy.STATELESS`, sin caché de solicitudes ni repositorio de contexto. Ninguna respuesta lleva `Set-Cookie`.
- **CSRF desactivado** a propósito: la API solo acepta `Authorization: Bearer` (nunca cookies), que un sitio de terceros no puede añadir.
- **CORS** en el Gateway: orígenes explícitos (`GATEWAY_CORS_ALLOWED_ORIGINS`, por defecto `http://localhost:3000`; se rechaza `*`), sin credenciales, métodos `GET/POST/PATCH/DELETE/OPTIONS`, headers `Authorization`, `Content-Type`, `X-Correlation-Id`.
- **Rutas públicas**: solo `GET /actuator/health`, `/actuator/health/liveness` y `/actuator/health/readiness`. Los demás endpoints de actuator devuelven 401 sin token y 404 con token.
- El Gateway es la primera barrera, **no** la única: cada servicio revalida, de modo que una llamada interna que lo eluda tampoco pasa.

## Audiencia `sanigest-api`

Keycloak añade `sanigest-api` al `aud` del access token mediante el mapper `sanigest-api-audience` (`oidc-audience-mapper`, solo access token) definido en los clientes `sanigest-local` y `sanigest-postman` de [realm-sanigest.json](../infrastructure/keycloak/realm-sanigest.json). Va en los clientes y no en un client scope porque declarar `clientScopes` en la importación eliminaría los scopes por defecto del realm.

### Actualizar un Keycloak que ya existe

`--import-realm` **no** modifica un realm que ya existe en el volumen. `docker compose up` ejecuta `keycloak-provisioner` ([provision-realm.sh](../infrastructure/keycloak/provision-realm.sh)), que añade el mapper si falta, junto con PKCE, los ajustes de tokens y los clientes de servicio. Es idempotente y no borra nada. Plan sin aplicar: `docker compose run --rm -e DRY_RUN=true keycloak-provisioner`. Después, cerrar sesión y volver a entrar para obtener un token nuevo.

Para comprobarlo, decodificar el access token (sin enviarlo a servicios externos) y verificar que `aud` contiene `sanigest-api` y `typ` es `Bearer`.

## Emisor fijo

`KC_HOSTNAME` (`KEYCLOAK_PUBLIC_URL`, por defecto `http://localhost:8080`) fija el `iss` de los tokens aunque los servicios descarguen el JWKS por la red interna (`http://keycloak:8080/...`, `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`). Así el navegador y los contenedores ven el mismo emisor.

## Tokens y sesiones (realm)

| Ajuste | Valor | Nota |
|---|---|---|
| Access token | 15 min (`accessTokenLifespan` 900) | Corto: limita el uso de un token filtrado; no hay revocación inmediata de access tokens (son autocontenidos) |
| Sesión SSO inactiva / máxima | 30 min / 10 h | — |
| Refresh token | Rotativo (`revokeRefreshToken`), sin reutilización (`refreshTokenMaxReuse` 0) | Cada refresh devuelve uno nuevo e invalida el anterior |
| Clientes | Públicos, Authorization Code + PKCE S256, sin *direct access grants* | Sin secreto en el navegador |
| Correo | `verifyEmail` y protección contra fuerza bruta | Los servicios exigen `email_verified` |
| HTTPS | `sslRequired: external` | Obligatorio fuera de localhost / redes privadas |

### Diagnóstico de "refresh token inválido"

Con rotación y reutilización 0, Keycloak rechaza (`invalid_grant`, *Stale token* / *Maximum allowed refresh token reuse exceeded*) un refresh token ya usado. **No se desactiva la rotación**; el cliente debe:

1. Serializar los refresh: una sola petición en vuelo; las demás esperan su resultado (*single-flight*). Dos pestañas o dos peticiones 401 simultáneas que refrescan a la vez son la causa habitual.
2. Sustituir siempre el refresh token por el que devuelve la respuesta (no reutilizar el anterior).
3. Guardar los tokens solo en memoria (nunca `localStorage`); al recargar la página, renovar con la sesión de Keycloak (`prompt=none`) o volver a iniciar sesión.
4. Ante `invalid_grant`, cerrar la sesión local y redirigir al login (no reintentar en bucle).
5. Revisar que el reloj del equipo y el del contenedor coinciden si aparecen errores de `nbf`/`iat`.

### Revocación

- Cerrar sesión (*logout* de Keycloak, `frontchannelLogout`) invalida la sesión y sus refresh tokens. Los access tokens ya emitidos siguen siendo válidos hasta expirar (≤ 15 min).
- Un cambio de **permisos o membresía** en SaniGest aplica de inmediato: Company Service consulta la membresía en cada operación (sin caché), así que suspender o dar de baja a un miembro surte efecto en la siguiente llamada aunque su token siga vigente.
- Deshabilitar una cuenta en Keycloak impide nuevos tokens; User Service puede marcarla como no ACTIVE para bloquearla antes de que expire el access token.

## Identidad interna y sincronización con Keycloak

**Propiedad de cada dato.**

| Dato | Fuente de verdad | En User Service |
|---|---|---|
| Nombre, apellido, correo, `email_verified` | Keycloak | Se sincronizan en cada `BootstrapUser` |
| UUID interno, estado (`ACTIVE`/`SUSPENDED`/`DEACTIVATED`), teléfono, avatar, locale, zona horaria, preferencias, `createdAt` | User Service | Nunca se tocan desde los claims |
| `issuer`, `subject` | Keycloak (inmutables) | Clave de vínculo; nunca cambian |
| Membresías, roles y permisos | Company Service | — |

**Orden del bootstrap** (`UserProvisioningService`, una transacción):

1. Firma, issuer, audiencia y `typ` (interceptor).
2. Faltan `iss`/`sub`/`iat` → `UNAUTHENTICATED`. `email_verified=false` → `PERMISSION_DENIED`. Faltan claims de perfil → `INVALID_ARGUMENT`.
3. `SELECT … FOR UPDATE` por `(issuer, subject)`; **nunca** por correo.
4. Si no existe, se crea (`USER_PROVISIONED`, auditoría append-only `identity_audit_events`).
5. Si existe, primero se comprueba el estado interno: un usuario `SUSPENDED` o `DEACTIVATED` se rechaza y **no** se reactiva porque Keycloak emita un JWT válido.
6. Sincronización: solo los campos de Keycloak, ignorando claims ausentes o en blanco (nunca se escribe `null`). `updated_at` y el registro de auditoría (`PROFILE_SYNCHRONIZED` / `EMAIL_CHANGED`, solo nombres de campos) cambian únicamente si algún valor cambió. Siempre devuelve el mismo UUID.

**Tokens obsoletos.** El `iat` del JWT ordena los cambios: `identity_synced_at` guarda el `iat` del último token aplicado y un token con `iat ≤ identity_synced_at` no sobrescribe nada. Así, un token viejo que llega tarde, por ejemplo con el correo anterior, no deshace una sincronización más reciente. Ese token sigue autenticando, pero:

- Company Service compara su correo con el correo **almacenado** (`CurrentUserResolver.resolveWithTokenEmail`), que ya es el nuevo.
- Para aceptar o rechazar una invitación hacen falta las tres cosas: correo del JWT = correo almacenado = correo de la invitación.

Granularidad: `iat` en segundos. Dos tokens del mismo segundo con datos distintos se resuelven en favor del primero aplicado; el siguiente token, ya posterior, corrige.

**UserInfo (evaluado y descartado).** Consultar `/userinfo` en cada bootstrap daría datos frescos, pero:

- Añade una dependencia síncrona de Keycloak en la ruta de cada solicitud.
- No mejora la garantía: el access token ya está firmado por Keycloak y su vida máxima es de 15 min.

Si Keycloak no está disponible no hay bypass: la validación JWT usa el JWKS cacheado y nunca se aceptan tokens sin verificar.

**Cambio de correo.**

- Conserva UUID, `issuer`/`subject` y membresías.
- El nuevo correo debe venir verificado (`email_verified=true`; si no, el bootstrap entero se rechaza).
- Debe ser único: lo garantiza la restricción única de la BD, no solo una consulta previa. Una colisión devuelve `ALREADY_EXISTS` (409) sin ninguna modificación parcial.
- Las invitaciones **no** se reasignan: una invitación enviada al correo anterior ya no puede aceptarse, y hay que invitar al correo nuevo.

**Linealización.** La aceptación usa la identidad resuelta en User Service justo antes de bloquear la invitación:

- Un cambio de correo confirmado antes de esa resolución se aplica a la aceptación.
- Uno posterior no la invalida retroactivamente: la aceptación usó el correo verificado vigente en ese instante.

Cubierto por los diez casos de `UserProvisioningIntegrationTest`, que sustituyen a `shouldPreserveOriginalProfile`:

- `shouldSynchronizeKeycloakManagedFields`, `shouldPreserveUserServiceManagedFields`, `shouldPreserveInternalUserId`, `shouldPreserveIdentityIssuerAndSubject`, `shouldPreserveCreatedAt`.
- `shouldNotUpdateTimestampWhenProfileIsUnchanged`, `shouldRejectConflictingEmailChange`, `shouldRejectUnverifiedEmailChange`, `shouldPreserveSuspendedUserStatus`, `shouldRejectStaleIdentityUpdates`.

Además cubren estos casos: `shouldRejectIdentityWithoutIssuedAt`, y las pruebas concurrentes `shouldApplyNewestTokenUnderConcurrentSync` y `shouldResolveConcurrentEmailCollision` (`@RepeatedTest`).

## Llamadas entre servicios

Cada llamada gRPC lleva dos identidades:

- **Usuario:** el JWT original, en `authorization`.
- **Servicio:** un token *client credentials* propio del servicio llamante, en `x-service-authorization`, con audiencia del destino, scope y una matriz llamante→método.

Detalle, matriz y pruebas: [service-to-service-auth.md](service-to-service-auth.md). Transporte: [grpc-tls.md](grpc-tls.md); TLS/mTLS está implementado y probado, pero **no** está activado en `compose.yml`. Deadline obligatorio y sin reintentos de escritura; ante indisponibilidad se deniega.

## Correlación

El Gateway acepta `X-Correlation-Id` solo si coincide con `^[A-Za-z0-9._-]{8,64}$` (si no, genera un UUID), lo devuelve en la respuesta (incluidos 401/403) y lo propaga como metadata gRPC `x-correlation-id`. Los servicios lo publican en el `Context` gRPC y Company Service lo guarda en `audit_events.correlation_id`.
