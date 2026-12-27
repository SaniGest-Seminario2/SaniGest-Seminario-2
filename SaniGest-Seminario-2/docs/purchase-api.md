# API de compras, gastos y activos (Purchasing Service)

Pantallas del frontend: `/purchases` (listado), `/purchases/new`, `/purchases/{id}` y `/purchases/{id}/edit`.

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC PurchaseService──▶ purchasing-service ──▶ PostgreSQL (purchases, purchase_lines,
                   (forma)                                    │                        purchase_sequences)
                                                              ├─ user-service      GetCurrentUser (autor del alta)
                                                              ├─ company-service   CheckPermissions
                                                              └─ catalog-service   GetProduct (líneas de compra)
```

- Mismo patrón que [supplier-api.md](supplier-api.md): el gateway solo valida la forma; el servicio valida el negocio,
  autoriza en Company Service (fail-closed) y escribe. Las llamadas remotas ocurren **fuera** de la transacción
  (`PurchaseFacade` → `PurchaseService @Transactional`).
- Todas las llamadas gRPC son delegadas (JWT del usuario + client credentials del servicio). Matriz en
  `config-data/*.yml` y [service-to-service-auth.md](service-to-service-auth.md): gateway → `PurchaseService/*`;
  purchasing → catalog `ProductService/GetProduct` (scope `sanigest.catalog.delegated`, provisionado en
  `infrastructure/keycloak/provision-realm.sh`).
- Contrato: `libraries/purchasing-contract/src/main/proto/purchase.proto`; cliente reutilizable:
  `libraries/grpc-communication/.../purchasing/PurchaseServiceClient`.

## Permisos por tipo

Los permisos ya existían en Company Service ([company-rbac.md](company-rbac.md)). El tipo decide cuál se exige:

| Tipo | Leer | Crear | Editar borrador |
|---|---|---|---|
| `PURCHASE` (compra de productos) | `PURCHASES_READ` | `PURCHASES_CREATE` | `PURCHASES_UPDATE` |
| `ASSET` (activo fijo) | `PURCHASES_READ` | `PURCHASES_CREATE` | `PURCHASES_UPDATE` |
| `EXPENSE` (gasto) | `EXPENSES_READ` | `EXPENSES_CREATE` | `EXPENSES_UPDATE` |

Con los roles actuales: OWNER y ADMIN, todo; PURCHASING_MANAGER, compras y activos; ACCOUNTANT, lee compras y
activos y crea/edita gastos; VIEWER, solo lectura. El listado pide ambos permisos de lectura en una sola consulta y
muestra los tipos permitidos (sin ninguno, o filtrando por un tipo no permitido: 403). Cambiar el tipo de un borrador
exige el permiso de edición de ambos tipos. Además, una compra exige `PRODUCTS_READ` del usuario (Catalog Service lo
comprueba al leer cada producto).

## Endpoints

Base: `/companies/{companyId}/purchases`. Respuestas con el envoltorio `{ success, message, data }`.

| Método | Ruta | Éxito |
|---|---|---|
| `GET` | `/` | 200 + página con `summary` |
| `GET` | `/{purchaseId}` | 200 + ficha |
| `POST` | `/` (cabecera `Idempotency-Key: <UUID>` obligatoria) | 201 + ficha |
| `PUT` | `/{purchaseId}` (cuerpo + `version`) | 200 + ficha |
| `GET` | `/{purchaseId}/receptions` | 200 + lo recibido y lo pendiente |
| `POST` | `/{purchaseId}/receptions` (cabecera `Idempotency-Key: <UUID>` obligatoria) | 201 + recepción y compra |
| `GET`, `POST` | `/{purchaseId}/supplier-notes` | ver [supplier-note-api.md](supplier-note-api.md) |

### Listado

| Parámetro | Valores |
|---|---|
| `search` | ≤ 100. Número, concepto, líneas, proveedor o factura; sin acentos ni mayúsculas; `%` y `_` literales |
| `type` | `PURCHASE`, `EXPENSE`, `ASSET` |
| `status` | `PAID`, `PENDING`, `PARTIAL` (registros por estado de pago) o `DRAFT` |
| `from`, `to` | `AAAA-MM-DD` sobre `documentDate`, inclusive. `from > to` → 400 `from: Debe ser anterior o igual a to` |
| `page`, `size` | 0–10000 y 1–100 (defecto 0 y 20) |
| `sort` | `-documentDate` (defecto) o `documentDate`; desempata por número |

`summary` (`purchases`, `expenses`, `assets`, `outstanding`, `paid`, `total`) suma **todos** los registros del filtro
(no solo la página), netos de [notas de proveedores](supplier-note-api.md), y **nunca** los borradores. Filas: `id, number, concept, lineCount, supplierId, supplierName,
documentDate, type, total, credited, debited, balance, paymentStatus, status`.

### Cuerpo de escritura

Comunes: `type`, `supplierId` (proveedor **ACTIVE** de la empresa; su nombre se guarda), `documentDate`,
`supplierInvoiceNumber?` (≤ 50), `receiptType` (`CREDITO_FISCAL`, `CONSUMO`, `COMPRAS`, `GASTOS_MENORES`, `OTRO`),
`ncf?` (`B`+10 dígitos o `E`+12; no se admite con `OTRO`), `paymentCondition` (`CASH`, `CREDIT`), `dueDate`
(obligatoria con `CREDIT` y ≥ `documentDate`; no se admite con `CASH`), `paymentMethod`, `paymentAccount` y `paymentReference?` (ver abajo), `notes?` (≤ 1000), `costType?` (ver abajo), `status` (`DRAFT` o
`REGISTERED`).

De contado, registrar exige `paymentMethod` (`CASH`, `TRANSFER`, `CARD`, `CHECK`) y `paymentAccount` (id de una
[cuenta de dinero](movement-api.md#cuentas-de-dinero)); con `TRANSFER` o `CHECK`, también `paymentReference` (≤ 50). En
un borrador son opcionales; con `CREDIT` no se admiten. Aquí solo se comprueba la forma de la cuenta: el catálogo es de
Billing Service. La ficha los devuelve, y son `null` en lo registrado antes de pedirlos.

`withholding?`: lo que se le retiene al proveedor, con la forma y las reglas de [withholdings.md](withholdings.md). Solo al registrar de
contado; a crédito se retiene en cada pago. La ficha devuelve `isrWithheld` e `itbisWithheld`, la suma de lo retenido.

**Para el 606 de la DGII**, todo registro guarda su tipo de gasto y separa bienes de servicios:

- `costType`: `PERSONNEL` (01), `WORK_SUPPLIES_SERVICES` (02), `LEASES` (03), `FIXED_ASSETS` (04), `REPRESENTATION` (05),
  `OTHER_DEDUCTIONS` (06), `FINANCIAL` (07), `EXTRAORDINARY` (08), `COST_OF_SALES` (09), `ASSET_ACQUISITION` (10) o
  `INSURANCE` (11). Sin él: 09 en compras, 10 en activos, 03 en alquileres y 02 en los demás gastos.
- `servicesAmount?` (gastos y activos): la parte del importe sin ITBIS que son servicios, sin superarlo; el resto son bienes.
  Sin él, un gasto es todo servicios y un activo, todo bienes. Una compra es de productos: siempre bienes, y no lo admite.
- `taxes?`: `{ selectiveTax, otherTaxes, legalTip, itbisToCost, itbisProportional }`, cada uno ≥ 0 y 0 si falta.
  - El selectivo, los otros impuestos o tasas y la propina legal **se suman al total** de la factura.
  - `itbisToCost` e `itbisProportional` son partes del ITBIS facturado: no lo cambian, y juntas no lo superan (400).
- La ficha devuelve `costType`, `goodsAmount`, `servicesAmount` y `taxes`. Lo registrado antes tomó los valores por defecto.

Por tipo (las propiedades de otro tipo son `campo no permitido`):

- `PURCHASE`: `lines` (1–200) de `{ productId, quantity, unitCost, discountPercent?, itbisRate }`, `receptionStatus`
  (`PENDING` o `COMPLETE`; `PARTIAL` solo lo ponen las [recepciones](#recepciones)), `warehouse?` (≤ 100). Cada producto debe existir en el catálogo de la empresa,
  ser de tipo `PRODUCT` y estar `ACTIVE`; su nombre se guarda.
- `ASSET`: `lines` de `{ description (≤ 200), quantity, unitCost, discountPercent?, itbisRate }`, `assetCategory`
  (`IT_EQUIPMENT`, `FURNITURE`, `MACHINERY`, `VEHICLES`, `OTHER`).
- `EXPENSE`: `expense: { category, concept (≤ 200), amount, itbisRate }`.

Números como **cadenas decimales** sin signo: `quantity` > 0 (≤ 4 decimales), `unitCost`/`amount` ≥ 0 (≤ 2),
`discountPercent` 0–100 (≤ 2), `itbisRate` 0–18 (≤ 2): ninguna factura cobra más que la tasa general, pero sí menos cuando el
ITBIS va sobre una parte del importe. Errores: 400 con `data: "campo: mensaje; ..."` y rutas como
`lines[0].quantity` o `expense.amount`.

Registrar (`status: REGISTERED`, en el alta o desde un borrador) exige además lo que un borrador puede dejar pendiente:

- `ncf`, salvo con `receiptType: OTRO`, y que no esté ya en otro registro del mismo proveedor (400 en `ncf`).
- `unitCost` de cada línea, o `expense.amount`, mayor que 0.
- `documentDate` no posterior a hoy ni de un [mes cerrado](month-close.md).

### Importes (los calcula el servidor)

HALF_UP a 2 decimales **por línea**; los totales suman los importes ya redondeados (`PurchaseCalculator`, misma regla
que la vista previa del frontend): `subtotal = round2(qty × costo)`, `descuento = round2(subtotal × % / 100)`,
`itbis = round2((subtotal − descuento) × tasa / 100)`. Gasto: `itbis = round2(importe × tasa / 100)`.
`total = subtotal − descuento + itbis + selectivo + otros impuestos + propina`.

Al registrar: `CASH` → `PAID`, `balance = 0.00`; `CREDIT` → `PENDING`, `balance = total`. Un borrador tiene
`paymentStatus: null` y `balance: "0.00"`. `PARTIAL` y `PAID` de las de crédito los mueven los pagos ([payable-api.md](payable-api.md)).

### Alta idempotente y número

- `Idempotency-Key` ausente o que no es UUID → 400. La misma clave en la empresa devuelve el registro ya creado (sin
  volver a escribir ni consultar el catálogo), también ante dos envíos simultáneos (índice único parcial).
- Número `CMP-000001` correlativo **por empresa** (`purchase_sequences`, `INSERT … ON CONFLICT … RETURNING`); se asigna
  también a los borradores y no cambia.

### Edición

Solo borradores. 409 si `version` no es la vigente o si el registro ya está `REGISTERED` (inmutable: se corrige con
las [notas del proveedor](supplier-note-api.md)). 404 si no existe en la empresa o el id no es un UUID.

### Recepciones

Solo para compras (`PURCHASE`) registradas; un borrador, un gasto o un activo dan 404. Ver exige `PURCHASES_READ` y
registrar, `PURCHASES_UPDATE`. Cada recepción es inmutable, lleva su número por empresa (`RCP-000001`) y suma sus
cantidades a las existencias ([stock-movements.md](stock-movements.md)).

`GET` devuelve `purchaseId`, `receptionStatus`, `purchaseVersion`, `products` (`{ productId, productName, ordered,
received, pending }`, un elemento por producto aunque esté en varias líneas) y `receptions` (`{ id, number,
receptionDate, notes, lines, createdBy, createdAt }`). Una compra registrada como `COMPLETE` aparece recibida entera y
sin recepciones.

Cuerpo del `POST`; la respuesta es `{ reception, purchase }`, con `purchase` igual que en el `GET`:

```json
{
  "receptionDate": "2026-12-15",
  "notes": null,
  "purchaseVersion": 0,
  "lines": [{ "productId": "…", "quantity": "4" }]
}
```

| Regla | Respuesta |
|---|---|
| `lines`: 1–200, sin productos repetidos, de la compra y con cantidad > 0 | 400 en `lines[i].…` |
| No se recibe más de lo pendiente | 400 `lines[i].quantity: Supera lo pendiente: N` |
| `receptionDate` no posterior a hoy ni de un [mes cerrado](month-close.md); `notes` ≤ 500 | 400 |
| `purchaseVersion` no es la vigente, o la compra ya se recibió completa | 409 |
| `Idempotency-Key` ya usada en la empresa | 201 con la recepción existente, sin sumar de nuevo |

La compra pasa a `PARTIAL` y, cuando no queda nada pendiente, a `COMPLETE`. La fila se bloquea (`FOR UPDATE`): dos
recepciones simultáneas no pueden superar lo comprado.

### Errores

| Situación | HTTP |
|---|---|
| Sin `Authorization` | 401 |
| Forma, reglas, proveedor inexistente/inactivo, producto inválido | 400 |
| Sin el permiso del tipo | 403 |
| No existe en la empresa | 404 |
| Versión vieja o registro ya registrado | 409 |
| Company/User/Catalog Service caídos o lentos | 503 / 504 |

## Desde una factura electrónica recibida

El alta puede partir de una factura que envió el proveedor: [received-invoice-api.md](received-invoice-api.md).

## Fuera de alcance (sin backend todavía)

La pestaña **Documentos** de la ficha no tiene API: depende de almacenamiento de archivos (documento de soporte).
Tampoco se puede anular un registro ni una recepción. **Pagos** usa [payable-api.md](payable-api.md).

## Datos

Tablas creadas por Hibernate (`purchases`, `purchase_lines`, `purchase_receptions`, `purchase_reception_lines`) más `db/purchases.sql` (idempotente): correlativo,
índices únicos (número, clave de idempotencia), índice del listado y CHECK de importes, vencimiento y estado de pago.
`search_text` guarda número, concepto, líneas, proveedor y factura sin acentos para la búsqueda.
