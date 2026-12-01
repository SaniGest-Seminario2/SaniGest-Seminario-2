# Pruebas locales con Postman

Importe `docs/SaniGest.local.postman_collection.json` y ejecute la colección en orden con **Run collection**. El archivo local ya contiene las credenciales administrativas tomadas de `.env`, las direcciones locales y la configuración de login. Las demás variables se generan automáticamente. La solicitud de crear usuario también obtiene el token administrativo si se ejecuta directamente. Para login y empresa, ejecute antes la creación de usuario y, después, el login.

El archivo local contiene credenciales: está excluido de Git y no debe compartirse. `SaniGest.postman_collection.json` es la plantilla versionada sin credenciales.

El flujo crea un usuario de prueba en Keycloak, inicia sesión y registra una empresa en PostgreSQL; comprueba además los errores de validación y autenticación. Cada ejecución guarda nuevos datos de prueba y no los elimina automáticamente. Los resultados aparecen en **Test Results**.

El login usa `sanigest-local`, una configuración OIDC para pruebas locales, no una API de clientes de negocio. El realm inicial la incluye; en un realm ya persistido hay que configurarla por separado, porque Keycloak no vuelve a importar automáticamente los cambios del archivo de realm. El flujo de contraseña se usa para pruebas locales.

Si se importó una versión anterior de la colección, elimínela de Postman antes de importar el archivo local nuevo. La respuesta 401 de la última solicitud es el resultado esperado para una petición sin token. Un 401 al crear usuario indica que falló la autenticación administrativa; las credenciales efectivas de Keycloak se establecieron al crear su base de datos y pueden diferir de `.env` si este se modificó después.
