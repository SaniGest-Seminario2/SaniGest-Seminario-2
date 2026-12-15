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

**Run collection** sobre las carpetas **Usuarios**, **Empresas**, **Invitaciones** y **Clientes**. Las carpetas de aceptación se ejecutan aparte (ver más abajo). Todas las respuestas se validan además con el test común *Formato ApiResponse*.

| Carpeta | Peticiones |
|---|---|
| Usuarios | Perfil sin inicializar (404), inicializar (200), inicializar otra vez (mismo UUID), obtener perfil (200), sin token (401), token manipulado (401) |
| Empresas | Crear empresa (201), datos inválidos (400), sin token (401) |
| Invitaciones | Crear invitación (201, guarda `invitation_id`), pendiente duplicada (409), rol OWNER (400), rol desconocido (400), campos no permitidos (400), sin token (401). Requiere ejecutar antes *Crear empresa*. Ver [company-invitation-api.md](company-invitation-api.md) |
| Clientes | Crear persona jurídica (201, RNC válido generado en cada ejecución, guarda `customer_id`), documento duplicado (409), persona física con valores por defecto (201), crédito fiscal sin documento (400), persona jurídica con cédula (400), dígito verificador inválido (400), valor de dropdown desconocido (400), campos no permitidos (400), sin token (401). Requiere ejecutar antes *Crear empresa*. Ver [customer-api.md](customer-api.md) |
| Aceptación · propietario | Crear invitación para `recipient_email` (201, guarda `invitation_id`), aceptar con la cuenta del propietario (403). Token de la colección |
| Aceptación · destinatario | Inicializar perfil del destinatario (200), aceptar (200, guarda `membership_id`), repetir (200, misma membresía), token con formato inválido (400), campos no permitidos (400), sin token (401). Token propio de la carpeta |
| Rechazo · propietario | Crear invitación para rechazar (201, guarda `decline_invitation_id`). Exige que no quede otra invitación PENDING para `recipient_email` en la empresa (si no, 409). Token de la colección |
| Rechazo · destinatario | Rechazar (200, `DECLINED`, sin token ni correo en la respuesta), repetir (200, idempotente), aceptar la rechazada sin su token (403 genérico). Mismo token propio que *Aceptación · destinatario* |
| Miembros, permisos e invitaciones | Mis empresas, empresa activa, mi membresía (guarda `membership_id`), mis permisos, comprobar permisos (200); empresa ajena (403); miembros paginados (guarda `member_user_id`), tamaño excesivo (400); cambiar rol (200), asignar OWNER (400), suspender/reactivar (200), suspenderse a sí mismo (403); invitaciones de la empresa, reenviar de inmediato (429), detalle, revocar y revocar otra vez (200); mis invitaciones; transferir a sí mismo (400); sin token (401). Las peticiones de miembros necesitan un segundo miembro (ejecutar antes las carpetas de aceptación). Ver [company-membership-management.md](company-membership-management.md) |
| Casos manuales | Token expirado, perfil suspendido, perfil desactivado, User Service detenido: una por una, preparando el entorno según la descripción de cada petición |

- Los tokens deben llevar `aud = sanigest-api`. Con un Keycloak creado antes de este cambio, añada el mapper de audiencia siguiendo [auth-architecture.md](auth-architecture.md#actualizar-un-keycloak-que-ya-existe); si no, todas las peticiones responden 401.
- *Perfil sin inicializar* solo responde 404 con un usuario recién registrado; en ejecuciones posteriores el test se omite.
- La ausencia de duplicados se comprueba en la base de datos:

```
docker compose exec user-db psql -U user_service -d sanigest_user -c "SELECT identity_issuer, identity_subject, COUNT(*) FROM users GROUP BY identity_issuer, identity_subject HAVING COUNT(*) > 1;"
```

- *Crear invitación* usa un destinatario ficticio nuevo en cada ejecución (`accountant+<marca>@example.com`, variable `invited_email`). El correo llega a Mailpit (`http://localhost:8025`) de forma asíncrona: el 201 no significa que ya se haya enviado. No copie el enlace de invitación en evidencias.

## Aceptación de invitaciones (dos cuentas)

El flujo completo está en [company-invitation-accept-api.md](company-invitation-accept-api.md#prueba-completa-con-postman-keycloak-y-mailpit).

- **Dos tokens separados.** La colección usa el token *SaniGest Local* (propietario). La carpeta **Aceptación · destinatario** tiene su propia autorización con el token *SaniGest Destinatario* y `prompt=login`, para que Keycloak pida credenciales aunque haya una sesión abierta. En **Authorization** de esa carpeta pulse **Get New Access Token** e inicie sesión con `recipient_email` (por defecto `accountant@example.com`). Nunca use el token del propietario para aceptar.
- **El token de invitación no se guarda en el archivo.** Tras *Crear invitación para el destinatario*, abra el correo en Mailpit, copie `token` del enlace (`#invitationId=…&token=…`) y péguelo solo en el **valor actual** (*Current value*) de `invitation_token`. Deje vacío el valor inicial y no exporte la colección con ese valor. Los scripts no lo imprimen.
- Orden: *Aceptación · propietario* (crear → 403 con la cuenta del propietario) y después *Aceptación · destinatario* (perfil → aceptar → repetir → casos de error).
- Si `recipient_email` ya tiene una invitación pendiente en esa empresa, la creación responde 409: use otra dirección ficticia `@example.com` y registre esa cuenta en Keycloak.

## Rechazo de invitaciones

`POST /invitations/{invitationId}/decline`, sin cuerpo. Solo el destinatario: Company Service compara el correo verificado **vigente** (JWT contrastado con User Service) con el de la invitación; no hace falta el token del enlace. Ejecute *Rechazo · propietario* y luego *Rechazo · destinatario* con el token *SaniGest Destinatario*. Tras el rechazo, Notification Service cancela el correo de esa invitación si aún no había empezado a enviarse ([notification-inbox.md](notification-inbox.md#9-bis-obsolescencia-de-correos-de-invitación)).

## Autenticación de servicio a servicio

Postman solo habla con el Gateway, que reenvía el JWT del usuario y añade su propio token *client credentials* (`x-service-authorization`) en cada llamada gRPC. No hace falta configurar nada en Postman. Antes de levantar el stack hay que definir `GATEWAY_SERVICE_CLIENT_SECRET` y `COMPANY_SERVICE_CLIENT_SECRET` en `.env`; `keycloak-provisioner` crea los clientes ([service-to-service-auth.md](service-to-service-auth.md)).
