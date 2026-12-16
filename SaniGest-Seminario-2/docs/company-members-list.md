# Listado de miembros con nombre y correo

`GET /companies/{companyId}/members?page=0&size=20&status=ACTIVE&role=CASHIER&q=ana`

Pantalla: `/team/members` (pestaña Usuarios). Permiso: `MEMBERS_READ` (lo tienen todos los roles de la empresa; ver
[company-rbac.md](company-rbac.md)).

## Respuesta

`ApiResponse.success("Miembros obtenidos", PageBody<MembershipBody>)`. Cada elemento:

| Campo | Origen | Nota |
|---|---|---|
| `firstName`, `lastName`, `email` | user-service | `null` si user-service no respondió o el usuario no existe |
| `role` | company-service | `OWNER`, `ADMIN`, … |
| `status` | company-service | `ACTIVE`, `SUSPENDED`, `INACTIVE` (sin `status`: ACTIVE y SUSPENDED) |
| `joinedAt` | company-service | instante UTC (ISO-8601) de alta de la membresía; el frontend lo muestra en `America/Santo_Domingo` |
| `membershipId`, `userId`, `companyId`, `updatedAt` | company-service | |

`q` (opcional, máx. 100 caracteres) busca, sin distinguir mayúsculas, en "nombre apellido" y en el correo. Los
comodines `%` y `_` se buscan literalmente. Orden: fecha de ingreso ascendente.

## Flujo

Nombre y correo viven en user-service, los roles en company-service. Para no copiar datos personales entre servicios,
company-service los pide por gRPC (`UserService/GetUserProfiles`) en cada listado, **fuera** de toda transacción
(`CompanyManagementFacade`):

- **Sin `q`**: página de membresías (autoriza `MEMBERS_READ`) → perfiles de esos IDs. Si user-service no está
  disponible (UNAVAILABLE / DEADLINE_EXCEEDED), se devuelve la página sin perfiles: rol y estado siguen siendo útiles.
- **Con `q`**: IDs candidatos por estado y rol (autoriza) → user-service filtra por texto → página restringida a las
  coincidencias (autoriza de nuevo). Aquí un fallo de user-service se propaga (503/504): sin él no se puede filtrar.
  Tope: 2 000 candidatos (400 si se supera; filtrar por estado o rol).

## Seguridad

- `GetUserProfiles` solo acepta IDs (1–500 por llamada) y nunca busca en toda la tabla de usuarios. user-service no
  conoce las empresas: confía en que el llamador autorizó antes, por eso la matriz `service-auth` solo la permite a
  `sanigest-company-service` ([service-to-service-auth.md](service-to-service-auth.md)); el gateway no la expone.
- Los mensajes y records con nombre o correo están marcados `SENSIBLE` y sus `toString()` solo muestran IDs.
- Sin caché: el nombre y el correo deben verse actualizados.
