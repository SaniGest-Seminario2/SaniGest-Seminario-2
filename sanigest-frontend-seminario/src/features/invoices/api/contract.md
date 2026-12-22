# Facturación: contrato

**Implementado en billing-service.** La referencia del backend es
[`SaniGest-Seminario-2/docs/invoice-api.md`](../../../../../SaniGest-Seminario-2/docs/invoice-api.md); este documento
resume lo que usa el frontend y debe coincidir con ella. Sigue las convenciones de compras: envoltorio, paginación,
`Idempotency-Key`, borrador e inmutabilidad, cálculo HALF_UP por línea, formato de los 400 y códigos HTTP.
`src/mocks/invoices.ts` lo simula para trabajar sin backend (`VITE_MOCK_INVOICES=true`). Los tipos están en
`../model/types.ts`: si cambia algo, se actualizan ambos en el mismo PR.

Pantallas: `/invoices` (listado), `/invoices/new`, `/invoices/{id}` y `/invoices/{id}/edit` (solo borradores).

## Permisos

Ya existen en Company Service (`CompanyPermission`, `CompanyRolePermissions`):

| Acción | Permiso | Roles |
|---|---|---|
| Listado y ficha | `INVOICES_READ` | Todos los roles de lectura (incluidos CASHIER y ACCOUNTANT) |
| Crear | `INVOICES_CREATE` | OWNER, ADMIN, BILLER |
| Editar un borrador | `INVOICES_CREATE` | Igual que crear |
| Anular (fuera de alcance) | `INVOICES_CANCEL` | OWNER, ADMIN |

**No existe `INVOICES_UPDATE`**: editar un borrador exige `INVOICES_CREATE` (quien puede crearlo puede corregirlo
antes de emitir). Además, cada línea exige `PRODUCTS_READ` (el servicio lee el producto en Catalog Service) y elegir
el cliente exige `CUSTOMERS_READ`.

## Endpoints

Base: `/companies/{companyId}/invoices`. Respuestas con el envoltorio `{ success, message, data }`.

| Método | Ruta | Éxito |
|---|---|---|
| `GET` | `/` | 200 + página con `summary` |
| `GET` | `/{invoiceId}` | 200 + ficha |
| `POST` | `/` (cabecera `Idempotency-Key: <UUID>` obligatoria) | 201 + ficha |
| `PUT` | `/{invoiceId}` (cuerpo + `version`) | 200 + ficha |

### Listado

| Parámetro | Valores |
|---|---|
| `search` | ≤ 100. Número, NCF o nombre del cliente; sin acentos ni mayúsculas |
| `status` | `PAID`, `PENDING`, `PARTIAL` (emitidas por estado de cobro) o `DRAFT` |
| `paymentCondition` | `CASH`, `CREDIT` |
| `from`, `to` | `AAAA-MM-DD` sobre `issueDate`, inclusive. `from > to` → 400 `from: Debe ser anterior o igual a to` |
| `page`, `size` | 0–10000 y 1–100 (defecto 0 y 20) |
| `sort` | `-issueDate` (defecto) o `issueDate`; desempata por número |

Filas: `id, number, customerId, customerName, issueDate, dueDate, paymentCondition, total, balance, paymentStatus
(PAID | PENDING | PARTIAL | null), status (DRAFT | ISSUED)`.

`summary { invoiced, collected, outstanding, count }` suma **todas** las facturas del filtro (no solo la página) y
**nunca** los borradores ni las anuladas (cuando existan). `collected = invoiced − outstanding`.

### Ficha

`id, companyId, number, status, receiptType, ncf, customerId, customerName, customerTaxId, paymentCondition,
issueDate, dueDate, notes, lines[], totals { subtotal, discount, itbis, total }, balance, paymentStatus, version,
createdAt, updatedAt`.

Cada línea: `productId, productName, productType (PRODUCT | SERVICE), quantity, unitPrice, discountPercent,
itbisRate, itbisExempt, subtotal, discount, itbis, total`.

### Cuerpo de escritura

| Campo | Regla |
|---|---|
| `customerId` | Cliente **ACTIVE** de la empresa. Su nombre y su RNC o cédula se guardan |
| `receiptType` | `CONSUMIDOR_FINAL` o `CREDITO_FISCAL`. Crédito fiscal exige que el cliente tenga RNC o cédula; si no, 400 en `receiptType` |
| `paymentCondition` | `CASH` o `CREDIT` |
| `issueDate` | `AAAA-MM-DD` |
| `dueDate` | Obligatoria con `CREDIT` y ≥ `issueDate`; con `CASH` no se admite (400 `dueDate: Solo aplica con pago a crédito`) |
| `notes?` | ≤ 1000 |
| `status` | `DRAFT` o `ISSUED` |
| `lines` | 1–200 de `{ productId, quantity, unitPrice, discountPercent?, itbisRate, itbisExempt? }` |

- Cada producto debe existir en el catálogo de la empresa, puede ser `PRODUCT` o `SERVICE` y debe estar `ACTIVE`;
  su nombre y su tipo se guardan.
- Números como **cadenas decimales** sin signo, con los límites de compras: `quantity` > 0 (≤ 4 decimales),
  `unitPrice` ≥ 0 (≤ 2), `discountPercent` e `itbisRate` 0–100 (≤ 2).
- **Exento frente a tasa 0**: la maqueta distingue "0%" (gravado a tasa 0) de "Exento". Una línea exenta
  envía `itbisRate: "0.00"` e `itbisExempt: true`; `itbisExempt: true` con otra tasa → 400. El importe es el mismo;
  la diferencia es para los reportes fiscales (606/607).
- **`ncf` no se admite** (400 `ncf: campo no permitido`): lo asigna el servidor.
- Propiedades desconocidas: `campo no permitido`. Los borradores se validan igual que las emitidas.

Errores: 400 con `data: "campo: mensaje; ..."` y rutas como `lines[0].quantity` o `lines[1].itbisRate`.

### Importes (los calcula el servidor)

HALF_UP a 2 decimales **por línea**; los totales suman los importes ya redondeados (misma regla que
`PurchaseCalculator` y que la vista previa, `src/shared/lib/decimal.ts`): `subtotal = round2(cantidad × precio)`,
`descuento = round2(subtotal × % / 100)`, `itbis = round2((subtotal − descuento) × tasa / 100)`,
`total = subtotal − descuento + itbis`.

### NCF, emisión y cobro

- El **NCF** lo asigna el servidor al emitir, con el siguiente correlativo de la serie del comprobante: `B01` (crédito
  fiscal) o `B02` (consumidor final) + 8 dígitos, por empresa (`ncf_sequences`, con rango autorizado y vencimiento
  opcionales: fuera de ellos, 400 en `receiptType`). Un borrador tiene `ncf: null`.
- Al emitir: `CASH` → `PAID`, `balance = 0.00`; `CREDIT` → `PENDING`, `balance = total`. Un borrador tiene
  `paymentStatus: null` y `balance: "0.00"`. `PARTIAL` y los cobros los moverá Cuentas por cobrar.

### Alta idempotente y número

- `Idempotency-Key` ausente o que no es UUID → 400. La misma clave en la empresa devuelve la factura ya creada, sin
  volver a escribir ni gastar otro NCF.
- Número interno `FAC-000001` correlativo por empresa; se asigna también a los borradores y no cambia.

### Edición

Solo borradores, con su `version`. 409 si `version` no es la vigente o si la factura ya está `ISSUED` (inmutable: las
correcciones serán notas de crédito o anulaciones). 404 si no existe en la empresa.

### Errores

| Situación | HTTP |
|---|---|
| Sin `Authorization` | 401 |
| Forma, reglas, cliente inexistente/inactivo, crédito fiscal sin RNC, producto inválido, `ncf` enviado | 400 |
| Sin permiso | 403 |
| No existe en la empresa | 404 |
| Versión vieja o factura ya emitida | 409 (enmascarado, como en compras) |
| Servicios dependientes caídos o lentos | 503 / 504 |

## Fuera de alcance

Cobros, anulación (`INVOICES_CANCEL`), notas de crédito y facturación electrónica (e-CF) no tienen API: la ficha no
los ofrece.

## Notas del frontend

- **Permisos**: `model/invoicesAccess.ts`. "+ Nueva factura" y "Editar" exigen `INVOICES_CREATE`, `CUSTOMERS_READ` y
  `PRODUCTS_READ`.
- **Cliente**: `features/customers/CustomerPicker.tsx` lee el listado de clientes (`docs/api/customers-list.md`),
  implementado en customer-service junto con facturación; `VITE_MOCK_INVOICES` registra también su mock. El
  vencimiento propuesto es `issueDate` + `creditTermDays` del cliente (campo **propuesto**: el backend aún no lo
  devuelve) o, si no lo trae, `defaultCreditTermDays` de la configuración.
- **ITBIS por defecto**: el del producto (su ficha, `taxRate`; en el catálogo `0.00` = exento) o, si no se puede leer,
  `itbisRate` de la configuración.
- **Payload**: `model/mappers.ts#toInvoiceRequest`. Nunca envía `ncf`; no envía `dueDate` con `CASH` ni un
  `discountPercent` vacío.
- **Errores 400**: `shared/forms/fieldPaths.ts#toFormFieldErrors` traduce `lines[0].quantity` a `lines.0.quantity`.
  El campo del formulario `lines.N.itbis` corresponde a `itbisRate`/`itbisExempt`.
- **409**: se relee la factura. Si ya está `ISSUED`, se avisa de que no puede editarse y se enlaza a la ficha; si no,
  flujo de conflicto de versión ("Cargar la versión actual").
- **504**: sin reintento automático. "Reintentar" repite el alta con la misma `Idempotency-Key`
  (`shared/hooks/useIdempotencyKey.ts`), que solo se renueva si cambian los datos tras un 400.
- **Importes**: la vista previa usa `shared/lib/decimal.ts`; tras guardar, la ficha y un borrador sin cambios muestran
  los totales del servidor.
