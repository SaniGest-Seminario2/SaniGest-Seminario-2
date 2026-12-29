# Perfil del usuario

Cada dato se cambia donde está su fuente de verdad ([auth-architecture.md](auth-architecture.md)).

| Dato | Se cambia en | Cómo |
|---|---|---|
| Teléfono e idioma | user-service | `PATCH /users/me` |
| Nombre y apellido | Keycloak | Acción `UPDATE_PROFILE` (`kc_action`); se sincronizan en el siguiente `POST /users/me/bootstrap` |
| Contraseña | Keycloak, desde "Mi perfil" | `POST /users/me/password` |
| Correo | — | No editable: es el usuario de acceso (`registrationEmailAsUsername`, `editUsernameAllowed=false`) |

El cambio de contraseña no usa la pantalla de Keycloak (`UPDATE_PASSWORD`) porque, pasados 5 minutos del login, Keycloak
exige iniciar sesión otra vez y parece que la sesión se cerró.

## `GET /users/me`

Perfil del usuario del JWT. 404 si todavía no se ejecutó el bootstrap.

## `PATCH /users/me`

```json
{ "phone": "809-555-0100", "locale": "en-US" }
```

- Al menos uno de los dos; el que no se envía no cambia.
- `locale`: idioma de la interfaz, `es-DO` o `en-US`. En `GET` llega vacío si el usuario aún no eligió.
- `phone`: `null` o vacío quita el teléfono. Formato: `DominicanPhone` (`libraries/validation`).
- Cualquier otro campo es 400 (`campo no permitido`).
- El usuario sale siempre del JWT. No depende de ninguna empresa ni permiso.

| Situación | HTTP |
|---|---|
| Actualizado (devuelve el perfil completo) | 200 |
| Teléfono o idioma inválido, cuerpo vacío o campo no permitido | 400 |
| Sin token o token inválido | 401 |
| Correo sin verificar o cuenta no activa | 403 |
| Perfil sin inicializar | 404 |

gRPC: `UserService/UpdateCurrentUser`, solo para `sanigest-gateway-service`. La fila se lee con `FOR UPDATE`, igual que en
el bootstrap, para que los dos cambios no se pisen.

## `POST /users/me/password`

```json
{ "currentPassword": "…", "newPassword": "…" }
```

1. Comprueba que la cuenta interna esté activa.
2. Comprueba la contraseña actual con un *password grant* y cierra la sesión que ese grant abre.
3. Guarda la nueva con `reset-password` de la API de administración, que aplica la `passwordPolicy` del realm.

La sesión del usuario sigue abierta, y también las que tenga en otros dispositivos.

| Situación | HTTP |
|---|---|
| Contraseña cambiada | 200 |
| Actual incorrecta (`currentPassword: …`) o nueva no válida (`newPassword: …`) | 400 |
| Cuenta bloqueada por intentos fallidos (`failureFactor` del realm) | 429 |
| Keycloak no disponible | 503 |

**Permisos.** El cliente `sanigest-user-service` tiene *direct access grants*, el scope `kc-admin-api` y el rol `realm-management/manage-users`: quien
obtenga `USER_SERVICE_CLIENT_SECRET` puede administrar todas las cuentas del realm. Lo crea `provision-realm.sh`. Las
contraseñas viajan del Gateway a user-service por gRPC, así que fuera de local ese canal necesita TLS
([grpc-tls.md](grpc-tls.md)). Ningún servicio las guarda ni las registra.
