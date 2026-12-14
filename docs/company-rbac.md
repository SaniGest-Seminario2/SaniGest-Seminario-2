# RBAC empresarial en Company Service

Este documento describe cómo SaniGest decide si un usuario puede ejecutar una operación **dentro de una empresa**. Está dirigido al equipo que implementa los casos de uso de Company Service y de los futuros microservicios de negocio.

## Qué es y qué no es

RBAC (*Role-Based Access Control*) empresarial: cada usuario tiene, en cada empresa a la que pertenece, **una membresía con un único rol**; cada rol tiene un **conjunto fijo de permisos**. Una operación se autoriza si la membresía del actor en *esa* empresa está `ACTIVE` y su rol incluye el permiso requerido.

| | Roles globales (plataforma) | Roles empresariales |
|---|---|---|
| Dónde viven | Keycloak (realm roles `USER`, `PLATFORM_ADMIN`) | Company Service (`company_memberships.role`) |
| Alcance | Toda la plataforma | Una empresa concreta |
| Ejemplos | Administrador de la plataforma | OWNER, ADMIN, CASHIER… |

Un `PLATFORM_ADMIN` de Keycloak **no** obtiene permisos en ninguna empresa por tener ese rol. Los roles empresariales nunca se guardan en Keycloak.

## Responsabilidades

| Componente | Responsable de |
|---|---|
| Keycloak | Identidad, credenciales, emisión de JWT, verificación de correo, roles globales |
| User Service | Perfil, UUID interno del usuario, estado global de la cuenta |
| Company Service | Empresas, membresías, roles y permisos empresariales, evaluación de autorización |

## Componentes

| Clase | Paquete | Función |
|---|---|---|
| `CompanyRole` | `enums` | Los 7 roles. El orden de declaración **no** implica jerarquía. |
| `CompanyPermission` | `enums` | Catálogo de permisos por dominio. |
| `CompanyRolePermissions` | `authorization` | Matriz estática e inmutable rol → permisos. Sin Spring ni base de datos. |
| `CompanyAuthorizationService` | `authorization` | Evalúa la autorización consultando la membresía. |
| `CompanyAccess` | `authorization` | Resultado inmutable de una autorización (sin entidades JPA). |

No hay tablas de roles ni de permisos: la política es código, revisable y probado.

## Reglas

- **Una membresía por empresa y usuario** (restricción única `company_id + user_id`), con un solo rol. Los roles comparten permisos: no hace falta ser CASHIER y VIEWER a la vez para leer productos.
- **Mínimo privilegio**: cada rol recibe solo lo que su función necesita.
- **Denegación por defecto**: sin membresía, con membresía `SUSPENDED`/`INACTIVE`, sin rol o sin permiso asignado explícitamente, la respuesta es "no". Un permiso nuevo no se concede a ningún rol hasta asignarlo en `CompanyRolePermissions` (una prueba obliga a revisarlo).
- **Aislamiento empresarial**: el permiso se evalúa siempre con `companyId + userId`. Ser OWNER de la empresa 1 no da nada en la 2. Autorizar tampoco sustituye filtrar los datos por `companyId`.
- **Sin fail-open**: si PostgreSQL falla, el error se propaga; nunca se convierte en un acceso concedido.
- **Crear una empresa no es un permiso empresarial.** Cualquier usuario autenticado, activo y verificado puede crear la suya (y queda como OWNER), aunque sea CASHIER, VIEWER o tenga membresías suspendidas en otras.

## Matriz de roles y permisos

Generada a partir de `CompanyRolePermissions`.

| Permiso | OWNER | ADMIN | BILLER | CASHIER | PURCHASING_MANAGER | ACCOUNTANT | VIEWER |
|---|:---:|:---:|:---:|:---:|:---:|:---:|:---:|
| `COMPANY_READ` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `COMPANY_UPDATE` | ✔ | ✔ |  |  |  |  |  |
| `COMPANY_DELETE` | ✔ |  |  |  |  |  |  |
| `MEMBERS_READ` | ✔ | ✔ |  |  |  |  |  |
| `MEMBERS_INVITE` | ✔ | ✔ |  |  |  |  |  |
| `MEMBERS_UPDATE_ROLE` | ✔ | ✔ |  |  |  |  |  |
| `MEMBERS_UPDATE_STATUS` | ✔ | ✔ |  |  |  |  |  |
| `INVITATIONS_READ` | ✔ | ✔ |  |  |  |  |  |
| `INVITATIONS_RESEND` | ✔ | ✔ |  |  |  |  |  |
| `INVITATIONS_REVOKE` | ✔ | ✔ |  |  |  |  |  |
| `CUSTOMERS_READ` | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `CUSTOMERS_CREATE` | ✔ | ✔ | ✔ |  |  |  |  |
| `CUSTOMERS_UPDATE` | ✔ | ✔ | ✔ |  |  |  |  |
| `CUSTOMERS_DELETE` | ✔ | ✔ |  |  |  |  |  |
| `PRODUCTS_READ` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `PRODUCTS_CREATE` | ✔ | ✔ |  |  | ✔ |  |  |
| `PRODUCTS_UPDATE` | ✔ | ✔ |  |  | ✔ |  |  |
| `PRODUCTS_DELETE` | ✔ | ✔ |  |  |  |  |  |
| `SUPPLIERS_READ` | ✔ | ✔ |  |  | ✔ | ✔ | ✔ |
| `SUPPLIERS_CREATE` | ✔ | ✔ |  |  | ✔ |  |  |
| `SUPPLIERS_UPDATE` | ✔ | ✔ |  |  | ✔ |  |  |
| `SUPPLIERS_DELETE` | ✔ | ✔ |  |  |  |  |  |
| `SALES_READ` | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `SALES_CREATE` | ✔ | ✔ | ✔ | ✔ |  |  |  |
| `SALES_UPDATE` | ✔ | ✔ | ✔ |  |  |  |  |
| `SALES_CANCEL` | ✔ | ✔ |  |  |  |  |  |
| `INVOICES_READ` | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `INVOICES_CREATE` | ✔ | ✔ | ✔ |  |  |  |  |
| `INVOICES_CANCEL` | ✔ | ✔ |  |  |  |  |  |
| `PAYMENTS_READ` | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `PAYMENTS_CREATE` | ✔ | ✔ |  | ✔ |  |  |  |
| `PAYMENTS_CANCEL` | ✔ | ✔ |  |  |  |  |  |
| `PURCHASES_READ` | ✔ | ✔ |  |  | ✔ | ✔ | ✔ |
| `PURCHASES_CREATE` | ✔ | ✔ |  |  | ✔ |  |  |
| `PURCHASES_UPDATE` | ✔ | ✔ |  |  | ✔ |  |  |
| `PURCHASES_CANCEL` | ✔ | ✔ |  |  | ✔ |  |  |
| `EXPENSES_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ |
| `EXPENSES_CREATE` | ✔ | ✔ |  |  |  | ✔ |  |
| `EXPENSES_UPDATE` | ✔ | ✔ |  |  |  | ✔ |  |
| `EXPENSES_CANCEL` | ✔ | ✔ |  |  |  |  |  |
| `INVENTORY_READ` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `INVENTORY_MANAGE` | ✔ | ✔ |  |  | ✔ |  |  |
| `FINANCE_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ |
| `FINANCE_MANAGE` | ✔ | ✔ |  |  |  | ✔ |  |
| `RECEIVABLES_READ` | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `RECEIVABLES_MANAGE` | ✔ | ✔ |  |  |  | ✔ |  |
| `PAYABLES_READ` | ✔ | ✔ |  |  | ✔ | ✔ | ✔ |
| `PAYABLES_MANAGE` | ✔ | ✔ |  |  |  | ✔ |  |
| `REPORTS_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ |
| `REPORTS_EXPORT` | ✔ | ✔ |  |  |  | ✔ |  |

Totales: OWNER 50, ADMIN 49, BILLER 13, CASHIER 10, PURCHASING_MANAGER 14, ACCOUNTANT 20, VIEWER 14.

Notas sobre la política:

- **OWNER** = ADMIN + `COMPANY_DELETE`, asignados explícitamente. `COMPANY_DELETE` es exclusivo de OWNER.
- **ADMIN** incluye borrar y cancelar en los dominios operativos ("gestión" completa de clientes, productos, proveedores, ventas, facturas, pagos, compras y gastos). Si se prefiere reservar `*_DELETE` o `*_CANCEL` a OWNER, se ajusta en un único lugar.
- **VIEWER** no ve la información de otros miembros (`MEMBERS_READ`) ni exporta reportes.
- Solo OWNER y ADMIN administran miembros e invitaciones.

## Protección del propietario (invariantes de dominio)

La matriz responde "¿este rol puede hacer esta acción?", pero **no** "¿puede hacerla sobre este objetivo?". Tener `MEMBERS_UPDATE_ROLE` no autoriza a asignar cualquier rol. Cuando se implementen esos casos de uso, deberán aplicar además:

1. OWNER no se asigna mediante invitaciones.
2. ADMIN no puede convertir a nadie en OWNER.
3. ADMIN no puede suspender ni eliminar la membresía del OWNER.
4. Nadie puede elevar sus propios privilegios.
5. Una empresa no puede quedar sin un OWNER activo.
6. La transferencia de propiedad es un flujo de negocio propio.
7. El actor debe estar autorizado para la acción **y** para actuar sobre el rol del objetivo.

Se distingue siempre el **actor** (usuario autenticado, resuelto con `CurrentUserResolver`) del **objetivo** (miembro o recurso afectado).

Las invariantes 1, 2 y 7 ya se aplican al crear invitaciones mediante `CompanyRoleDelegationPolicy`: solo OWNER asigna ADMIN y nadie asigna OWNER. Ver [company-invitations.md](company-invitations.md#política-de-delegación). Las demás operaciones (cambio de rol, suspensión, transferencia) todavía no existen.

## Uso

```java
// Capa de entrada (gRPC): resolver la identidad fuera de cualquier transacción.
var actor = currentUserResolver.resolve();

// Exigir un permiso en la empresa indicada.
authorization.requirePermission(companyId, actor.userId(), CompanyPermission.MEMBERS_INVITE);

// O consultar sin lanzar excepción.
if (authorization.hasPermission(companyId, actor.userId(), CompanyPermission.REPORTS_EXPORT)) { ... }

// O comprobar la pertenencia y decidir con el rol.
CompanyAccess access = authorization.requireActiveMembership(companyId, actor.userId());
```

Secuencia de una operación protegida:

```text
Cliente ─▶ Gateway ─▶ Company (gRPC, JWT validado)
                         ├─ CurrentUserResolver ─▶ User Service      (fuera de transacción)
                         └─ CompanyAuthorizationService
                               └─ SELECT membresía ACTIVE (company_id, user_id)  [solo lectura]
                                    ├─ sin membresía / sin permiso ─▶ PERMISSION_DENIED
                                    └─ permitido ─▶ caso de uso
```

Errores:

| Situación | Resultado |
|---|---|
| Actor ausente (`userId` nulo) | `UNAUTHENTICATED` |
| `companyId` nulo o ≤ 0 | `INVALID_ARGUMENT` |
| Sin membresía, membresía no activa o rol sin permiso | `PERMISSION_DENIED`, siempre con el mismo mensaje genérico (no revela si la empresa existe) |
| Permiso nulo | Error de programación (excepción); nunca concede |
| Fallo de base de datos | Se propaga (`INTERNAL` vía `ErrorMapper`) |

## Limitaciones actuales

- Ningún caso de uso usa todavía el servicio: solo existe `POST /companies`, que no requiere permisos.
- Una comprobación aislada no es atómica con la modificación posterior. Las operaciones sensibles deben autorizar y modificar dentro de la misma transacción (y, si aplica, con control de concurrencia).
- Sin caché: cada evaluación consulta la base. Una suspensión se aplica en la siguiente consulta.
- Las 3 empresas creadas antes de las membresías no tienen miembros, así que nadie tiene permisos sobre ellas.
- Sigue pendiente validar la audiencia (`aud`) del JWT en todos los servicios.

## Estrategia futura: autorización entre microservicios

No implementado. Cuando existan Sales, Catalog, Finance, etc., Company Service seguirá siendo la autoridad de membresías y expondrá una operación interna:

```protobuf
rpc CheckPermission(CheckPermissionRequest) returns (CheckPermissionResponse);
```

Requisitos para esa integración:

- Autenticación entre servicios (además de la identidad del usuario).
- Propagación segura de la identidad del usuario y validación de audiencia.
- Deadlines y manejo de indisponibilidad con **denegación segura** (nunca fail-open).
- Evaluación siempre por empresa y prevención de escalamiento de privilegios.
- Sin replicar `company_memberships` en otras bases ni acceso directo a Company DB.
