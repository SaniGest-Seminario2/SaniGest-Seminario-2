# Keycloak para desarrollo local

Keycloak gestiona la identidad de SaniGest. Docker Compose inicia Keycloak y una base PostgreSQL independiente con almacenamiento persistente. El realm `sanigest` solo tiene los roles de realm `USER` y `PLATFORM_ADMIN`; los roles y permisos por empresa viven en company-service ([docs/company-rbac.md](../../docs/company-rbac.md)). Clientes:

| Cliente | Tipo | Uso |
|---|---|---|
| `sanigest-local` | Público, Authorization Code + PKCE S256 | Frontend (`http://localhost:3000/`) |
| `sanigest-postman` | Público, Authorization Code + PKCE S256 | Colección Postman |
| `sanigest-gateway-service` | Confidencial, solo client credentials | Llamadas gRPC del gateway ([service-to-service-auth.md](../../docs/service-to-service-auth.md)) |
| `sanigest-company-service` | Confidencial, solo client credentials | Llamadas gRPC de company-service a user-service |
| `sanigest-customer-service` | Confidencial, solo client credentials | Llamadas gRPC de customer-service a user-service y company-service (`CheckPermissions`) |
| `sanigest-purchasing-service` | Confidencial, solo client credentials | Llamadas gRPC de purchasing-service a user-service y company-service (`CheckPermissions`) |
| `sanigest-catalog-service` | Confidencial, solo client credentials | Llamadas gRPC de catalog-service a user-service, company-service (`CheckPermissions`) y purchasing-service (`GetSupplier`) |
| `sanigest-user-service` | Confidencial, client credentials y password grant | Cambio de contraseña desde "Mi perfil": comprueba la actual y guarda la nueva (`realm-management/manage-users`, [user-profile.md](../../docs/user-profile.md)) |

Ningún otro cliente tiene Direct Access Grants habilitado, y ningún otro puede administrar usuarios.

Desde la raíz del proyecto, copia `.env.example` a `.env` y sustituye las contraseñas por valores propios. En PowerShell:

```powershell
Copy-Item .env.example .env
# Edita .env y establece las contraseñas.
docker compose up -d keycloak
docker compose logs -f keycloak
```

Abre http://localhost:8080 y accede a la consola de administración con las credenciales de `.env`. En el selector de realms, elige `sanigest` y comprueba los roles en **Realm roles**. Si cambias `KEYCLOAK_PORT`, usa ese puerto en la URL. El administrador inicial pertenece al realm `master` y es distinto de los usuarios de la aplicación.

Para detener los contenedores sin borrar datos, ejecuta `docker compose down`. El volumen `keycloak-db-data` conserva la base de datos; eliminarlo también elimina los usuarios y la configuración persistida. Las credenciales de PostgreSQL y del administrador se usan al inicializar sus respectivos datos: cambiar `.env` después no cambia por sí solo las contraseñas existentes.

## Importación y migración del realm

`realm-sanigest.json` se importa solo cuando el realm aún no existe (`--import-realm`, estrategia `IGNORE_EXISTING`). Editarlo después no cambia un realm ya persistido. Por eso existe [provision-realm.sh](provision-realm.sh), que `docker compose up` ejecuta como servicio de una sola vez (`keycloak-provisioner`) antes de arrancar gateway y company-service. El script:

- Asegura los ajustes de tokens: access token de 15 min y rotación de refresh token sin reutilización.
- Asegura los idiomas: español (predeterminado) e inglés.
- Asegura PKCE S256, la ausencia de direct grants y el mapper de audiencia `sanigest-api` en los clientes públicos; si faltan, los crea con la definición del JSON.
- Asegura los client scopes `sanigest.user.delegated`, `sanigest.company.delegated`, `sanigest.customer.delegated`, `sanigest.purchasing.delegated` y `sanigest.catalog.delegated` con sus mappers de audiencia.
- Asegura el acceso al panel de plataforma: el rol `PLATFORM_ADMIN`, la referencia `otp` en el paso del código de verificación y el mapper `sanigest-amr` en `sanigest-local`. No asigna el rol a nadie: eso lo hace [platform-admin.sh](platform-admin.sh) ([docs/platform-panel.md](../../docs/platform-panel.md)).
- Asegura los clientes confidenciales de servicio: los secretos salen de `.env` y se quita `default-roles-sanigest` de su service account.

Garantías:

- **Idempotente**: compara antes de escribir, así que una segunda ejecución informa `Cambios aplicados: 0`.
- **No destructivo**: nunca elimina el realm, usuarios, credenciales ni clientes, y no toca usuarios humanos. Solo quita asociaciones de scopes y roles de los dos clientes de servicio que gestiona.
- **Sin secretos en la salida**: los secretos pasan a `kcadm` por stdin y se comparan en memoria.
- **Fallo explícito**: si el realm no existe, o si un secreto falta o tiene menos de 32 caracteres, termina con error.

```bash
docker compose run --rm -e DRY_RUN=true keycloak-provisioner   # lista los cambios pendientes sin aplicarlos
docker compose run --rm keycloak-provisioner                   # los aplica
```

En dry-run, los pasos que dependen de un objeto aún inexistente (los scopes de un cliente por crear) se informan al crear ese objeto.

Verificado el 2026-12-15 con Keycloak 26.8.2:

- **Realm existente** (volumen persistente con 2 usuarios): faltaba el mapper `sanigest-api` en los dos clientes públicos. Se aplicaron 35 cambios, la segunda ejecución aplicó 0 y se conservaron los 2 usuarios.
- **Importación nueva**: se aplicaron 31 cambios, la segunda ejecución 0 y la rotación de secreto 1.

La importación nueva fallaba antes («Unable to find composite realm role: uma_authorization»): el JSON no declaraba `offline_access` ni `uma_authorization`, a los que `default-roles-sanigest` hace referencia. Ahora están declarados.

## Issuer, hostname y salud (OBS-CONFIG-004, OBS-SEC-002, OBS-INFRA-006)

`KC_HOSTNAME` fija el issuer canónico (`http://localhost:8080/realms/sanigest`) aunque los servicios lleguen a Keycloak por `keycloak:8080` (`KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`). Los tokens obtenidos desde el host y desde la red de Docker llevan el mismo `iss`, que debe coincidir con `KEYCLOAK_ISSUER_URI`. Las claves se descargan del JWKS interno (`KEYCLOAK_JWK_SET_URI`), que solo es accesible dentro de la red de Docker y se valida con el mismo issuer.

La imagen de Keycloak no incluye curl ni wget. El healthcheck abre `/dev/tcp/127.0.0.1/9000` con bash y comprueba `GET /health/ready`, en el puerto de gestión, que no se publica al host.

Local usa HTTP y `start-dev`. En producción hacen falta `start` con HTTPS, un `KC_HOSTNAME` https y un issuer https en los servicios, además de los mismos clientes y scopes, aprovisionados con este script u otro mecanismo equivalente.

## Idiomas

Las pantallas y los correos de Keycloak están en español e inglés. El frontend pide el idioma de la aplicación en cada login (`ui_locales`), así que el tema oculta el selector de Keycloak. Los textos propios están en `themes/sanigest/login/messages/` y en `TEXTS` de `resources/js/sanigest.js`; el resto son los de Keycloak. Un cambio se hace en los dos idiomas.

## Pantallas de acceso y registro

El tema `sanigest` se monta desde `themes/sanigest` y extiende las plantillas de Keycloak para conservar sus formularios, validaciones y flujos. En una instalación nueva el realm lo selecciona automáticamente y habilita el registro con correo como nombre de usuario. Los usuarios registrados reciben solo el rol de realm `USER` (vía `default-roles-sanigest`); su acceso a cada empresa lo decide company-service. El registro público debe revisarse antes de usarlo fuera de desarrollo.

Si el realm ya existe, reinicia el contenedor para montar el tema y en la consola de administración selecciona el realm `sanigest`: en **Realm settings > Themes**, elige `sanigest` como **Login theme**; en **Realm settings > Login**, habilita **User registration** y **Email as username**. Guarda los cambios. La importación inicial no modifica un realm existente.

Para visualizar las pantallas desde una aplicación es necesario configurar un cliente OIDC y sus URL de redirección. También se pueden comprobar mediante el enlace de inicio de sesión de un cliente existente. La recuperación de contraseña requiere habilitarla y configurar SMTP; el ejemplo no activa una casilla ficticia de términos. La opción «Recordar mi correo» guarda únicamente el correo en el almacenamiento local del navegador, no la contraseña ni la sesión. Keycloak conserva sus campos de nombre y apellido y muestra los errores de validación correspondientes.

Esta configuración usa `start-dev` y publica el puerto solo en localhost: es exclusivamente para desarrollo. Para producción se requieren, entre otros, modo de producción, HTTPS, hostname, secretos gestionados fuera del repositorio y respaldos de la base de Keycloak.
