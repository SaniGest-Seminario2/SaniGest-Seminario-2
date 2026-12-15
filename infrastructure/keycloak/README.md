# Keycloak para desarrollo local

Keycloak gestiona la identidad de SaniGest. Docker Compose inicia Keycloak y una base PostgreSQL independiente con almacenamiento persistente. El realm inicial `sanigest` contiene los roles `OWNER`, `ADMIN`, `OPERATOR` y `VIEWER`; todavía no hay clientes, usuarios de aplicación ni permisos de API configurados.

Desde la raíz del proyecto, copia `.env.example` a `.env` y sustituye las contraseñas por valores propios. En PowerShell:

```powershell
Copy-Item .env.example .env
# Edita .env y establece las contraseñas.
docker compose up -d keycloak
docker compose logs -f keycloak
```

Abre http://localhost:8080 y accede a la consola de administración con las credenciales de `.env`. En el selector de realms, elige `sanigest` y comprueba los roles en **Realm roles**. Si cambias `KEYCLOAK_PORT`, usa ese puerto en la URL. El administrador inicial pertenece al realm `master` y es distinto de los usuarios de la aplicación.

Para detener los contenedores sin borrar datos, ejecuta `docker compose down`. El volumen `keycloak-db-data` conserva la base de datos; eliminarlo también elimina los usuarios y la configuración persistida. Las credenciales de PostgreSQL y del administrador se usan al inicializar sus respectivos datos: cambiar `.env` después no cambia por sí solo las contraseñas existentes.

El archivo `realm-sanigest.json` se importa solo cuando el realm aún no existe. Editarlo después de la primera importación no actualiza el realm existente; los cambios posteriores deben administrarse explícitamente en Keycloak.

## Pantallas de acceso y registro

El tema `sanigest` se monta desde `themes/sanigest` y extiende las plantillas de Keycloak para conservar sus formularios, validaciones y flujos. En una instalación nueva el realm lo selecciona automáticamente y habilita el registro con correo como nombre de usuario. Los usuarios registrados no reciben automáticamente ninguno de los cuatro roles de SaniGest. El registro público debe revisarse antes de usarlo fuera de desarrollo.

Si el realm ya existe, reinicia el contenedor para montar el tema y en la consola de administración selecciona el realm `sanigest`: en **Realm settings > Themes**, elige `sanigest` como **Login theme**; en **Realm settings > Login**, habilita **User registration** y **Email as username**. Guarda los cambios. La importación inicial no modifica un realm existente.

Para visualizar las pantallas desde una aplicación es necesario configurar un cliente OIDC y sus URL de redirección. También se pueden comprobar mediante el enlace de inicio de sesión de un cliente existente. La recuperación de contraseña requiere habilitarla y configurar SMTP; el ejemplo no activa una casilla ficticia de términos. La opción «Recordar mi correo» guarda únicamente el correo en el almacenamiento local del navegador, no la contraseña ni la sesión. Keycloak conserva sus campos de nombre y apellido y muestra los errores de validación correspondientes.

Esta configuración usa `start-dev` y publica el puerto solo en localhost: es exclusivamente para desarrollo. Para producción se requieren, entre otros, modo de producción, HTTPS, hostname, secretos y respaldos apropiados. Al crear las APIs habrá que configurar la validación de JWT, audiencia y conversión de roles; el realm por sí solo no protege endpoints. La URL del emisor debe ser accesible y coherente tanto para los clientes como para los servicios que validen los tokens.
