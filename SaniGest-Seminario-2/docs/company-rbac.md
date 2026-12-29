# RBAC empresarial en Company Service

Este documento describe cómo SaniGest decide si un usuario puede ejecutar una operación **dentro de una empresa**. Está dirigido al equipo que implementa los casos de uso de Company Service y de los futuros microservicios de negocio.

## Qué es y qué no es

RBAC (*Role-Based Access Control*) empresarial: cada usuario tiene, en cada empresa a la que pertenece, **una membresía con un único rol**; cada rol tiene un **conjunto fijo de permisos**. Una operación se autoriza si la membresía del actor en *esa* empresa está `ACTIVE` y su rol incluye el permiso requerido.

| | Roles globales (plataforma) | Roles empresariales |
|---|---|---|
| Dónde viven | Keycloak (realm roles `USER`, `PLATFORM_ADMIN`) | Company Service (`company_memberships.role`) |
| Alcance | Toda la plataforma | Una empresa concreta |
| Ejemplos | Administrador de la plataforma | OWNER, ADMIN, CASHIER… |

Un `PLATFORM_ADMIN` de Keycloak **no** obtiene permisos en ninguna empresa por tener ese rol: solo abre el [panel de plataforma](platform-panel.md), que muestra consumo y estado. Los roles empresariales nunca se guardan en Keycloak.

## Responsabilidades

| Componente | Responsable de |
|---|---|
| Keycloak | Identidad, credenciales, emisión de JWT, verificación de correo, roles globales |
| User Service | Perfil, UUID interno del usuario, estado global de la cuenta |
| Company Service | Empresas, membresías, roles y permisos empresariales, evaluación de autorización |

## Componentes

| Clase | Paquete | Función |
|---|---|---|
| `CompanyRole` | `enums` | Los 8 roles. El orden de declaración **no** implica jerarquía. |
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

| Permiso | OWNER | ADMIN | BILLER | CASHIER | SELLER | PURCHASING_MANAGER | ACCOUNTANT | VIEWER |
|---|:---:|:---:|:---:|:---:|:---:|:---:|:---:|:---:|
| `COMPANY_READ` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `COMPANY_UPDATE` | ✔ | ✔ |  |  |  |  |  |  |
| `COMPANY_DELETE` | ✔ |  |  |  |  |  |  |  |
| `COMPANY_OWNERSHIP_TRANSFER` | ✔ |  |  |  |  |  |  |  |
| `COMPANY_SETTINGS_READ` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `COMPANY_SETTINGS_UPDATE` | ✔ | ✔ |  |  |  |  |  |  |
| `SUBSCRIPTION_READ` | ✔ | ✔ |  |  |  |  |  |  |
| `SUBSCRIPTION_MANAGE` | ✔ |  |  |  |  |  |  |  |
| `MEMBERS_READ` | ✔ | ✔ |  |  |  |  |  |  |
| `MEMBERS_INVITE` | ✔ | ✔ |  |  |  |  |  |  |
| `MEMBERS_UPDATE_ROLE` | ✔ | ✔ |  |  |  |  |  |  |
| `MEMBERS_UPDATE_STATUS` | ✔ | ✔ |  |  |  |  |  |  |
| `MEMBERS_REMOVE` | ✔ | ✔ |  |  |  |  |  |  |
| `INVITATIONS_READ` | ✔ | ✔ |  |  |  |  |  |  |
| `INVITATIONS_RESEND` | ✔ | ✔ |  |  |  |  |  |  |
| `INVITATIONS_REVOKE` | ✔ | ✔ |  |  |  |  |  |  |
| `CUSTOMERS_READ` | ✔ | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `CUSTOMERS_CREATE` | ✔ | ✔ | ✔ |  | ✔ |  |  |  |
| `CUSTOMERS_UPDATE` | ✔ | ✔ | ✔ |  |  |  |  |  |
| `CUSTOMERS_DELETE` | ✔ | ✔ |  |  |  |  |  |  |
| `PRODUCTS_READ` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `PRODUCTS_COST_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ | ✔ |
| `PRODUCTS_CREATE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `PRODUCTS_UPDATE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `PRODUCTS_DELETE` | ✔ | ✔ |  |  |  |  |  |  |
| `SUPPLIERS_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ | ✔ |
| `SUPPLIERS_CREATE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `SUPPLIERS_UPDATE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `SUPPLIERS_DELETE` | ✔ | ✔ |  |  |  |  |  |  |
| `SALES_READ` | ✔ | ✔ | ✔ |  |  |  | ✔ | ✔ |
| `SALES_CREATE` | ✔ | ✔ | ✔ |  |  |  |  |  |
| `SALES_UPDATE` | ✔ | ✔ | ✔ |  |  |  |  |  |
| `SALES_CANCEL` | ✔ | ✔ |  |  |  |  |  |  |
| `INVOICES_READ` | ✔ | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `INVOICES_CREATE` | ✔ | ✔ | ✔ |  | ✔ |  |  |  |
| `INVOICES_CANCEL` | ✔ | ✔ |  |  |  |  |  |  |
| `INVOICES_RESEND` | ✔ | ✔ | ✔ |  |  |  |  |  |
| `PAYMENTS_READ` | ✔ | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `PAYMENTS_CREATE` | ✔ | ✔ |  | ✔ | ✔ |  |  |  |
| `PAYMENTS_CANCEL` | ✔ | ✔ |  |  |  |  |  |  |
| `PURCHASES_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ | ✔ |
| `PURCHASES_CREATE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `PURCHASES_UPDATE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `PURCHASES_CANCEL` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `EXPENSES_READ` | ✔ | ✔ |  |  |  |  | ✔ | ✔ |
| `EXPENSES_CREATE` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `EXPENSES_UPDATE` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `EXPENSES_CANCEL` | ✔ | ✔ |  |  |  |  |  |  |
| `INVENTORY_READ` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `INVENTORY_MANAGE` | ✔ | ✔ |  |  |  | ✔ |  |  |
| `FINANCE_READ` | ✔ | ✔ |  |  |  |  | ✔ | ✔ |
| `FINANCE_MANAGE` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `MONTHS_CLOSE` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `MONTHS_REOPEN` | ✔ | ✔ |  |  |  |  |  |  |
| `RECEIVABLES_READ` | ✔ | ✔ | ✔ | ✔ | ✔ |  | ✔ | ✔ |
| `RECEIVABLES_MANAGE` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `PAYABLES_READ` | ✔ | ✔ |  |  |  | ✔ | ✔ | ✔ |
| `PAYABLES_MANAGE` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `CASH_SESSIONS_READ` | ✔ | ✔ |  |  |  |  | ✔ |  |
| `REPORTS_READ` | ✔ | ✔ |  |  |  |  | ✔ | ✔ |
| `INSIGHTS_READ` | ✔ | ✔ |  |  |  |  | ✔ | ✔ |
| `REPORTS_EXPORT` | ✔ | ✔ |  |  |  |  | ✔ |  |

Totales: OWNER 62, ADMIN 59, BILLER 14, CASHIER 8, SELLER 10, PURCHASING_MANAGER 15, ACCOUNTANT 25, VIEWER 16.

`INSIGHTS_READ` (proyección y alertas) exige además el plan Pro ([subscriptions.md](subscriptions.md)).

Notas sobre la política:

- **OWNER** = ADMIN + `COMPANY_DELETE` + `COMPANY_OWNERSHIP_TRANSFER` + `SUBSCRIPTION_MANAGE`, asignados explícitamente. Son exclusivos de OWNER (una prueba lo exige).
- **ADMIN** incluye borrar y cancelar en los dominios operativos ("gestión" completa de clientes, productos, proveedores, ventas, facturas, pagos, compras y gastos). Si se prefiere reservar `*_DELETE` o `*_CANCEL` a OWNER, se ajusta en un único lugar.
- **VIEWER** no ve la información de otros miembros (`MEMBERS_READ`) ni exporta reportes.
- Solo OWNER y ADMIN administran miembros e invitaciones.
- **`PRODUCTS_COST_READ`**: BILLER, CASHIER y SELLER consultan el catálogo (precio, existencias), pero Catalog Service les omite
  costo, beneficio, margen y valor de las existencias.
- **CASHIER** cobra, no factura, y no ve las ventas de la empresa: sin `SALES_READ` no hay módulo de ventas y el listado
  de facturas llega sin totales. Sí ve cada factura y las cuentas por cobrar, que necesita para cobrar.
- **SELLER** (vendedor de mostrador) vende y fía en el punto de venta, y cobra en su propio turno de caja: es CASHIER más
  `INVOICES_CREATE` y `CUSTOMERS_CREATE` (registrar a quien le fía). No ve las ventas de la empresa ni los turnos de otros, no
  acredita facturas y no ve costos.

## Segregación de funciones

En una pyme pocas personas cubren muchas tareas; la matriz separa los pares de mayor riesgo:

| Riesgo | Quién hace una parte | Quién hace la otra |
|---|---|---|
| Facturar y quedarse con el cobro | BILLER factura (`INVOICES_CREATE`) | CASHIER cobra (`PAYMENTS_CREATE`) |
| Comprar y pagarse | PURCHASING_MANAGER registra compras y proveedores | ACCOUNTANT paga (`PAYABLES_MANAGE`) |
| Crear un proveedor ficticio y pagarle | PURCHASING_MANAGER crea proveedores | ACCOUNTANT paga, no crea proveedores |

SELLER junta las dos primeras partes a propósito: en un mostrador, quien vende recibe el dinero. Lo compensan el arqueo de su
turno, que revisan OWNER, ADMIN y ACCOUNTANT, y que no puede anular lo que facturó. Si quieres separarlas, usa BILLER y CASHIER.

OWNER y ADMIN acumulan ambas partes. ACCOUNTANT registra gastos y también los paga: es habitual en una pyme, y el control
que lo compensa es que OWNER o ADMIN revisen los gastos.

Pendiente de decidir por el negocio o al crear cada operación:

- **Descuentos**: BILLER y SELLER pueden aplicar hasta 100 % por línea en **Facturación** (el punto de venta no lo ofrece). Falta un tope por rol o una aprobación.
- **Arqueo**: el cajero ve el efectivo esperado antes de contar. Un cierre ciego se lo mostraría después.
- **Precio de venta**: `PRODUCTS_UPDATE` permite a PURCHASING_MANAGER cambiarlo, no solo el costo.
- **`PURCHASES_CANCEL`** en PURCHASING_MANAGER: al existir la anulación, no debería anular sus propias compras registradas.
- **Valores por defecto de documentos**: BILLER y PURCHASING_MANAGER no tienen `COMPANY_SETTINGS_READ` (expone saldos), así
  que sus formularios usan 18 % de ITBIS, 30 días de crédito y los decimales por defecto, no los configurados. Hace falta
  una lectura aparte de solo esos valores.
- **Permisos sin operación**: `COMPANY_UPDATE`, `COMPANY_DELETE`, todos los `*_DELETE` y `*_CANCEL`,
  `SALES_CREATE` y `SALES_UPDATE` están declarados, pero ningún servicio
  los comprueba todavía. `SALES_CREATE` duplica `INVOICES_CREATE`: una venta es una factura emitida. Las [cotizaciones](quote-api.md) y las [facturas recurrentes](recurring-invoice-api.md) usan los permisos de facturas.
- **`INVENTORY_READ` e `INVENTORY_MANAGE`** los comprueba Catalog Service en el historial de existencias y en los
  [ajustes](product-api.md#ajustes-y-conteo-físico).
- **`FINANCE_READ` y `FINANCE_MANAGE`** los comprueba Billing Service en ingresos y egresos
  ([movement-api.md](movement-api.md)). El catálogo de cuentas lo lee también quien registra ventas, cobros, compras o
  pagos, sin ver los movimientos.
- **`REPORTS_EXPORT`** lo comprueba Billing Service al exportar ingresos y egresos. En ventas solo lo aplica el frontend
  (el CSV se arma en el navegador con datos que el rol ya puede leer).

## Protección del propietario (invariantes de dominio)

La matriz responde "¿este rol puede hacer esta acción?", pero **no** "¿puede hacerla sobre este objetivo?". Tener `MEMBERS_UPDATE_ROLE` no autoriza a asignar cualquier rol. Por eso los casos de uso aplican además:

1. OWNER no se asigna mediante invitaciones.
2. ADMIN no puede convertir a nadie en OWNER.
3. ADMIN no puede suspender ni eliminar la membresía del OWNER.
4. Nadie puede elevar sus propios privilegios.
5. Una empresa no puede quedar sin un OWNER activo.
6. La transferencia de propiedad es un flujo de negocio propio.
7. El actor debe estar autorizado para la acción **y** para actuar sobre el rol del objetivo.

Se distingue siempre el **actor** (usuario autenticado, resuelto con `CurrentUserResolver`) del **objetivo** (miembro o recurso afectado).

Todas se aplican hoy:

| Invariante | Dónde |
|---|---|
| 1, 2 | `CompanyRoleDelegationPolicy` (crear invitación, cambiar rol): solo OWNER asigna ADMIN y nadie asigna OWNER. |
| 3, 4, 7 | `MembershipManagementPolicy`: nadie se administra a sí mismo; el OWNER no se suspende, no se da de baja ni cambia de rol; solo se administra a quien se podría haber asignado ese rol. Revocar o reenviar una invitación exige poder asignar su rol. |
| 5 | Modelo de **un único OWNER**: índice único parcial `uk_company_memberships_single_owner` y `CHECK (role <> 'OWNER' OR status = 'ACTIVE')`; la entidad rechaza suspender o dar de baja al OWNER. |
| 6 | `TransferOwnership`: solo el OWNER; el destino debe ser un miembro ACTIVE; el anterior queda como ADMIN. |

Detalles, máquina de estados y concurrencia en [company-membership-management.md](company-membership-management.md).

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

- Una comprobación aislada no es atómica con la modificación posterior. Las operaciones sensibles deben autorizar y modificar dentro de la misma transacción (y, si aplica, con control de concurrencia).
- Sin caché: cada evaluación consulta la base. Una suspensión se aplica en la siguiente consulta.
- Las 3 empresas creadas antes de las membresías no tienen miembros, así que nadie tiene permisos sobre ellas.
- La audiencia (`aud = sanigest-api`) y el tipo de token (`typ = Bearer`) del JWT se validan en el Gateway y en cada servicio (ver [auth-architecture.md](auth-architecture.md)).

## Autorización entre microservicios

Company Service es la autoridad de membresías y ya expone la operación que usan Customer, Purchasing y Catalog, y usarán Sales, Finance, etc.:

```protobuf
rpc CheckPermissions(CheckPermissionsRequest) returns (CheckPermissionsResponse);
// company_id + 1..50 nombres de permiso → allowed (todos), decisión por permiso y rol.
```

Se evalúa para el **usuario del JWT reenviado** (delegación de identidad): sin membresía ACTIVE todas las decisiones son `false` y no se indica el motivo. Sin caché: una suspensión o un cambio de rol aplican a la siguiente comprobación. El cliente (`CompanyServiceClient.checkPermissions`) tiene deadline obligatorio; ante indisponibilidad el servicio llamante debe **denegar** (nunca fail-open).

Garantías actuales:

- **Autenticación entre servicios.** Cada llamada lleva, además del JWT del usuario, el token *client credentials* del servicio llamante, con audiencia `sanigest-company-service`, scope `sanigest.company.delegated` y presencia en la matriz llamante→método ([service-to-service-auth.md](service-to-service-auth.md)). Hoy solo el gateway figura en la matriz. Cada servicio nuevo necesita su propio cliente confidencial y una fila explícita.
- **Usuario activo.** El UUID lo resuelve User Service, que exige correo verificado y estado `ACTIVE`; un usuario suspendido en SaniGest queda denegado aunque su JWT siga vigente.
- **Fail-closed.** Si User Service o la base no responden, la llamada termina en error gRPC y nunca en `allowed=true`.
- **Sin dependencias circulares.** Company Service llama a User Service y nunca al revés.
- **Estado de la empresa.** Hoy la empresa no tiene ciclo de vida propio (activa/suspendida). Cuando exista, debe ser una condición más en `CompanyAuthorizationService`.

Primer servicio consumidor: **customer-service** (`CUSTOMERS_*`, ver [customer-api.md](customer-api.md)), con su cliente confidencial `sanigest-customer-service` en `provision-realm.sh` y una fila en `sanigest.security.service-auth.callers` limitada a `CheckPermissions`. Cada servicio nuevo repite ese patrón:

- Su cliente confidencial en Keycloak (en `provision-realm.sh`) y su fila en `sanigest.security.service-auth.callers`.
- Evaluación siempre por empresa y prevención de escalamiento de privilegios.
- Sin replicar `company_memberships` en otras bases ni acceso directo a Company DB.
