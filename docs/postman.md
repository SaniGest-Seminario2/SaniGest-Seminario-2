# Pruebas locales con Postman

Importe `docs/SaniGest.postman_collection.json` (colección **SaniGest API**). Las peticiones pasan por el Gateway (`http://localhost:8082`) y se autentican con un usuario de Keycloak mediante Authorization Code + PKCE. La colección no contiene credenciales. Si importó una versión anterior, elimínela antes de importar esta.

## Requisitos

1. Servicios levantados: `docker compose up -d --build`.
2. Cliente `sanigest-postman` en el realm `sanigest`: público, solo *Standard flow*, redirect URI `https://oauth.pstmn.io/v1/callback`, *PKCE Method* `S256` y client scope por defecto `basic` (aporta el claim `sub`). El archivo de realm ya lo incluye y se importa al crear Keycloak desde cero (`docker compose down -v`); Keycloak no reimporta un realm existente.

## Obtener el token

1. Abra la colección (clic en **SaniGest API**) → **Authorization**.
2. Pulse **Get New Access Token**. Se abrirá el login de Keycloak en el navegador.
3. Inicie sesión o use **Crear cuenta**; verifique el correo en Mailpit (`http://localhost:8025`).
4. Pulse **Use Token**. Dura 5 minutos; después solicite otro.

## Ejecutar

**Run collection** sobre las carpetas **Usuarios**, **Empresas** e **Invitaciones**. Todas las respuestas se validan además con el test común *Formato ApiResponse*.

| Carpeta | Peticiones |
|---|---|
| Usuarios | Perfil sin inicializar (404), inicializar (200), inicializar otra vez (mismo UUID), obtener perfil (200), sin token (401), token manipulado (401) |
| Empresas | Crear empresa (201), datos inválidos (400), sin token (401) |
| Invitaciones | Crear invitación (201, guarda `invitation_id`), pendiente duplicada (409), rol OWNER (400), rol desconocido (400), campos no permitidos (400), sin token (401). Requiere ejecutar antes *Crear empresa*. Ver [company-invitation-api.md](company-invitation-api.md) |
| Casos manuales | Token expirado, perfil suspendido, perfil desactivado, User Service detenido: una por una, preparando el entorno según la descripción de cada petición |

- *Perfil sin inicializar* solo responde 404 con un usuario recién registrado; en ejecuciones posteriores el test se omite.
- La ausencia de duplicados se comprueba en la base de datos:

```
docker compose exec user-db psql -U user_service -d sanigest_user -c "SELECT identity_issuer, identity_subject, COUNT(*) FROM users GROUP BY identity_issuer, identity_subject HAVING COUNT(*) > 1;"
```

- *Crear invitación* usa un destinatario ficticio nuevo en cada ejecución (`accountant+<marca>@example.com`, variable `invited_email`). El correo llega a Mailpit (`http://localhost:8025`) de forma asíncrona: el 201 no significa que ya se haya enviado. No copie el enlace de invitación en evidencias.
