# Pruebas locales con Postman

Importe `docs/SaniGest.postman_collection.json` (colección **SaniGest API**). Todas las peticiones pasan por el Gateway (`http://localhost:8082`) y se autentican con un usuario real de Keycloak mediante Authorization Code + PKCE. La colección no contiene credenciales. Si importó una versión anterior, elimínela de Postman antes de importar esta. El archivo `SaniGest.local.postman_collection.json` (flujo antiguo con contraseña de administrador) ya no es necesario.

## Requisitos

1. Servicios levantados: `docker compose up -d --build`.
2. Cliente `sanigest-postman` en el realm `sanigest`: público, solo *Standard flow*, redirect URI `https://oauth.pstmn.io/v1/callback` y *PKCE Method* `S256`. En Keycloak 26.x este selector está en **Settings → Capability config**. El archivo de realm ya lo incluye, pero Keycloak no vuelve a importar un realm que ya existe, así que en un entorno existente hay que crearlo desde la consola.

## Obtener el token

1. Abra la colección → pestaña **Authorization** (OAuth 2.0, ya configurada).
2. Pulse **Get New Access Token**. Se abrirá el navegador con el login de Keycloak.
3. Registre un usuario nuevo o inicie sesión. Si se registra, verifique el correo en Mailpit (`http://localhost:8025`).
4. Pulse **Use Token**. Las peticiones heredan este token. Cuando venza (5 minutos por defecto), solicite uno nuevo.

## Ejecutar

Use **Run collection** sobre las carpetas 1 y 2. Los resultados aparecen en **Test Results**.

| Carpeta | Casos |
|---|---|
| 1. Usuario actual | TC-01 a TC-07 |
| 2. Empresas | Crear empresa (201), validación (400), sin token (401) |
| 3. Pruebas manuales | TC-08 a TC-11: se envían una por una, después de preparar el entorno según la descripción de cada petición |

Notas:

- **TC-01** solo responde 404 la primera vez, con un usuario sin perfil local. En ejecuciones posteriores se marca como omitido.
- **TC-06** modifica el `sub` del token real y conserva la firma original. Si Postman no expone el token a los scripts, usa un token falsificado; en ambos casos se espera 401.
- **TC-07** y **TC-08** se omiten mientras las variables `expired_token` y `unverified_token` estén vacías. Para TC-07, copie un access token, espere a que venza y péguelo en `expired_token`.
- **TC-12** (ausencia de duplicados) se comprueba en la base de datos:

```
docker compose exec user-db psql -U user_service -d sanigest_user -c "SELECT identity_issuer, identity_subject, COUNT(*) FROM users GROUP BY identity_issuer, identity_subject HAVING COUNT(*) > 1;"
```

Cada creación de empresa usa un RNC aleatorio de 9 dígitos y no se elimina automáticamente.
