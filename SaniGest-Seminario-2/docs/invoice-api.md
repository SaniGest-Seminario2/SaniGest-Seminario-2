# API de facturas (Billing Service)

Pantallas del frontend: `/pos` (punto de venta: emite de contado con este mismo `POST`), `/invoices` (listado), `/invoices/new`, `/invoices/{id}` y `/invoices/{id}/edit` (solo
borradores). El selector de cliente del formulario usa el listado de clientes (más abajo).

## Arquitectura

```
Frontend ──REST──▶ gateway-service ──gRPC InvoiceService──▶ billing-service ──▶ PostgreSQL (invoices, invoice_lines,
                   (forma)                                   │                     invoice_sequences, ncf_sequences)
                                                             ├─ user-service      GetCurrentUser (autor del alta)
                                                             ├─ company-service   CheckPermissions
                                                             ├─ customer-service  GetCustomer (cliente de la factura)
                                                             └─ catalog-service   GetProduct (líneas)
```

- Mismo patrón que [purchase-api.md](purchase-api.md): el gateway solo valida la forma; el servicio valida el negocio,
  autoriza en Company Service (fail-closed) y escribe. Las llamadas remotas ocurren **fuera** de la transacción
  (`InvoiceFacade` → `InvoiceService @Transactional`). El número interno y el NCF se asignan dentro de la
  transacción: si se revierte, no se consumen.
- Todas las llamadas gRPC son delegadas (JWT del usuario + client credentials del servicio). Matriz en
  `config-data/*.yml` y [service-to-service-auth.md](service-to-service-auth.md): gateway → `InvoiceService/*`;
  billing → customer `CustomerService/GetCustomer` (scope `sanigest.customer.delegated`) y catalog
  `ProductService/GetProduct`, `ReserveStock` y `ReleaseStock` (scope `sanigest.catalog.delegated`). Scope y cliente propios
  (`sanigest.billing.delegated`, `sanigest-billing-service`) en `infrastructure/keycloak/provision-realm.sh`.
- Contrato: `libraries/billing-contract/src/main/proto/invoice.proto`; cliente reutilizable:
  `libraries/grpc-communication/.../billing/InvoiceServiceClient`.
- Puertos: HTTP 8089 (solo actuator), gRPC 50056. Base de datos propia `billing-db` (`BILLING_DB_PASSWORD`).

## Permisos

Ya existían en Company Service ([company-rbac.md](company-rbac.md)):

| Acción | Permiso | Roles |
|---|---|---|
| Listado y ficha | `INVOICES_READ` | OWNER, ADMIN, BILLER, CASHIER, SELLER, ACCOUNTANT, VIEWER |
| Totales del listado (sin él, `summary: null`) | `SALES_READ` | OWNER, ADMIN, BILLER, ACCOUNTANT, VIEWER |
| Crear | `INVOICES_CREATE` | OWNER, ADMIN, BILLER, SELLER |
| Editar un borrador (y emitirlo) | `INVOICES_CREATE` | Igual que crear |
| Corregir o anular una emitida con una [nota de crédito](credit-note-api.md) | `INVOICES_CANCEL` | OWNER, ADMIN |

**No existe `INVOICES_UPDATE`**: quien puede crear una factura puede corregir su borrador antes de emitirla. Además,
escribir exige `CUSTOMERS_READ` (Customer Service lo comprueba al leer el cliente) y `PRODUCTS_READ` (Catalog Service,
al leer cada producto). Los tres roles con `INVOICES_CREATE` los tienen.

## Endpoints

Base: `/companies/{companyId}/invoices`. Respuestas con el envoltorio `{ success, message, data }`.

| Método | Ruta | Éxito |
|---|---|---|
| `GET` | `/` | 200 + página con `summary` |
| `GET` | `/{invoiceId}` | 200 + ficha |
| `GET` | `/usage` | 200 + `{ "used": 12, "max": 300 }`: emitidas este mes y las que incluye el plan (`null` = sin límite). Exige `SALES_READ` |
| `POST` | `/` (cabecera `Idempotency-Key: <UUID>` obligatoria) | 201 + ficha |
| `PUT` | `/{invoiceId}` (cuerpo + `version`) | 200 + ficha |

### Listado

| Parámetro | Valores |
|---|---|
| `search` | ≤ 100. Número, NCF o nombre del cliente; sin acentos ni mayúsculas; `%` y `_` literales |
| `status` | `PAID`, `PENDING`, `PARTIAL` (emitidas por estado de cobro) o `DRAFT` |
| `paymentCondition` | `CASH`, `CREDIT` |
| `from`, `to` | `AAAA-MM-DD` sobre `issueDate`, inclusive. `from > to` → 400 `from: Debe ser anterior o igual a to` |
| `page`, `size` | 0–10000 y 1–100 (defecto 0 y 20) |
| `sort` | `-issueDate` (defecto) o `issueDate`; desempata por número |

```json
{
  "items": [{ "id": "…", "number": "FAC-000012", "customerId": "…", "customerName": "Comercial Duarte SRL",
    "issueDate": "2026-12-20", "dueDate": "2027-01-19", "paymentCondition": "CREDIT", "total": "11800.00",
    "balance": "11800.00", "credited": "0.00", "paymentStatus": "PENDING", "status": "ISSUED" }],
  "page": 0, "size": 20, "totalElements": 1, "totalPages": 1,
  "summary": { "invoiced": "11800.00", "collected": "0.00", "outstanding": "11800.00", "count": 1 }
}
```

`summary` suma **todas** las facturas emitidas del filtro (no solo la página) y **nunca** los borradores. Es neto de
notas de crédito, en la fecha de la factura.
`collected = invoiced − outstanding`. Filtrar por `status=DRAFT` da un `summary` en cero.

### Ficha

`id, companyId, number, status (DRAFT | ISSUED), receiptType, ncf, customerId, customerName, customerTaxId, issuerName, issuerTaxId,
issuer { legalName, address, municipality, province, email }, ncfExpiresOn, paymentCondition, issueDate, dueDate, notes, paymentMethod, paymentAccount, paymentReference, lines[], totals { subtotal, discount, itbis, total }, balance,
credited, paymentStatus, version, createdAt, updatedAt`. `credited` es la suma de sus notas de crédito.
`isrWithheld` e `itbisWithheld`, lo que retuvo el cliente al pagar ([withholdings.md](withholdings.md)).

`issuer.email` solo viene si la empresa marca "Mostrar el correo de la empresa en los documentos".
`issuer` y `ncfExpiresOn` (vencimiento de la secuencia, si la tiene) se guardan al emitir para la factura impresa. Son `null`
en los borradores y en las facturas emitidas antes de guardarlos.

`incomeType` y `taxes { selectiveTax, otherTaxes, legalTip }` siempre vienen; `taxes` está dentro de `totals.total`.

Cada línea: `productId, productName, productType (PRODUCT | SERVICE), unit, quantity, unitPrice, discountPercent,
itbisRate, itbisExempt, subtotal, discount, itbis, total`. Nombre, tipo y unidad del producto (`unit` es `null` en
líneas antiguas), y nombre y documento del cliente, son los
del momento de guardar.

`paymentMethod`, `paymentAccount` y `paymentReference` son `null` a crédito y en las facturas de contado anteriores a que
se pidieran.

### Cuerpo de escritura

| Campo | Regla |
|---|---|
| `customerId` | UUID de un cliente **ACTIVE** de la empresa |
| `receiptType` | `CONSUMIDOR_FINAL`, `CREDITO_FISCAL`, `REGIMEN_ESPECIAL` o `GUBERNAMENTAL`. Salvo el primero, exigen que el cliente tenga RNC o cédula (400 en `receiptType`). Al emitir debe ser uno de los que la empresa marcó en Configuración, Fiscal |
| `paymentCondition` | `CASH` o `CREDIT` |
| `issueDate` | `AAAA-MM-DD`. Al emitir, no posterior a hoy ni de un [mes cerrado](month-close.md) (400 en `issueDate`) |
| `dueDate` | Obligatoria con `CREDIT` y ≥ `issueDate`; con `CASH`, 400 `dueDate: Solo aplica con pago a crédito` |
| `paymentMethod`, `paymentAccount` | Medio (`CASH`, `TRANSFER`, `CARD`, `CHECK`) e id de una [cuenta](movement-api.md#cuentas-de-dinero) activa. Obligatorios al emitir de contado, opcionales en un borrador; con `CREDIT`, 400 |
| `paymentReference?` | ≤ 50. Obligatoria al emitir de contado con `TRANSFER` o `CHECK`; con `CREDIT`, 400 |
| `notes?` | ≤ 1000 |
| `incomeType?` | Tipo de ingreso para el [607](tax-report-607-608.md): `OPERATIONS` (por defecto), `FINANCIAL`, `EXTRAORDINARY`, `RENTAL`, `ASSET_SALE` u `OTHER` |
| `taxes?` | `{ selectiveTax?, otherTaxes?, legalTip? }`, cada uno ≥ 0 (≤ 2 decimales); ausente = 0 |
| `status` | `DRAFT` o `ISSUED` |
| `lines` | 1–200 de `{ productId, quantity, unitPrice, discountPercent?, itbisRate, itbisExempt? }` |

- Cada producto debe existir en el catálogo de la empresa, ser `PRODUCT` o `SERVICE` y estar `ACTIVE` (400 en
  `lines[i].productId`).
- **Existencias**: al emitir (`status: ISSUED`), cada producto que controla inventario debe tener existencias para la
  suma de sus líneas (400 en `lines[i].quantity: Existencias insuficientes: disponibles N`). Se reservan antes de guardar. Los borradores y los
  servicios no se limitan ([stock-movements.md](stock-movements.md)).
- **Precio unitario del catálogo:** Billing reemplaza el `unitPrice` de cada línea por el precio de venta (sin ITBIS) que tiene el artículo en Catalog Service al guardar, también al emitir un borrador. El valor enviado solo se valida por formato. Para rebajar un precio se usa `discountPercent`. Si Catalog Service no devuelve un precio válido, la factura no se guarda (500). Excepción: un borrador que salió de una [cotización](quote-api.md) conserva los precios cotizados, y uno que creó una [factura recurrente](recurring-invoice-api.md), los que ya tiene.
- Números como cadenas decimales sin signo: `quantity` > 0 (≤ 4 decimales), `unitPrice` ≥ 0 (≤ 2), `discountPercent`
  0–100 (≤ 2), ausente = 0.
- **`itbisRate`**: solo las tasas de la DGII, 18, 16 o 0.
- **Exento frente a tasa 0**: una línea exenta envía `itbisRate: "0.00"` e `itbisExempt: true`. `itbisExempt: true`
  con otra tasa → 400 `lines[i].itbisRate: Una línea exenta debe tener tasa 0`. El importe es el mismo; la marca sirve
  a los reportes fiscales (606/607).
- **Régimen especial**: no lleva ITBIS. Todas las líneas van con tasa 0; con otra, 400 en `lines[i].itbisRate`. `itbisExempt` sigue marcando solo
  los artículos que son exentos para todos.
- **`ncf` no se admite** (400 `ncf: campo no permitido`), como cualquier otra propiedad desconocida.
- Los borradores se validan igual que las emitidas, salvo las existencias, la fecha futura y el mes cerrado. Errores 400 con `data: "campo: mensaje; ..."`.

### Importes

Los calcula el servidor: HALF_UP a 2 decimales **por línea** y los totales suman los importes ya redondeados
(`InvoiceCalculator`, misma regla que compras y que la vista previa del frontend):
`subtotal = round2(cantidad × precio)`, `descuento = round2(subtotal × % / 100)`,
`itbis = round2((subtotal − descuento) × tasa / 100)`, `total = subtotal − descuento + itbis`. El total de la factura suma además `taxes`.

### Propina y otros impuestos

`taxes` lleva la propina legal, el impuesto selectivo y otros impuestos o tasas. Los escribe quien factura: SaniGest no los calcula ni sabe a
qué artículos se aplican. Forman parte del total y del saldo, pero no son ingreso de la empresa ni base del ITBIS o de la
[retención de ISR](withholdings.md).

- Una factura con importe sin ITBIS de 0 no los admite (400 en `taxes`), porque sus notas de crédito no podrían repartirlos.
- Las [notas de crédito](credit-note-api.md#propina-y-otros-impuestos) los devuelven en proporción.
- Las cotizaciones y las facturas recurrentes no los llevan: se agregan en el borrador.

### Número, NCF, emisión y cobro

- **Número interno** `FAC-000001`, correlativo por empresa (`invoice_sequences`); se asigna también a los borradores
  y no cambia.
- **NCF**: se asigna al emitir (alta con `ISSUED` o edición de un borrador a `ISSUED`) con el siguiente valor de la
  serie del comprobante, por empresa (`ncf_sequences`): `B01` (crédito fiscal), `B02` (consumidor final), `B14` (regímenes
  especiales) o `B15` (gubernamental) + 8 dígitos.
  Un borrador tiene `ncf: null`. Índice único `(company_id, ncf)` como garantía final.
- **Rango autorizado (DGII)**: `ncf_sequences.range_end` y `expires_on` limitan la serie. Sin rango cargado, o fuera de él, la
  emisión es 400 en `receiptType` (falta el rango, secuencia agotada o vencida) y no se consume nada; el borrador se puede
  guardar. Se carga en Empresa y equipo, Comprobantes.
- **Emisor**: `issuerName` e `issuerTaxId` son el nombre y RNC de la empresa al emitir; no cambian después. `null` en un
  borrador y en las emitidas antes de guardarlos.
- **e-NCF**: con modalidad electrónica la serie es `E31`, `E32`, `E44` o `E45` y la factura se envía a la DGII; estados, reenvío y API de
  rangos en [electronic-invoicing.md](electronic-invoicing.md).
- Al emitir: `CASH` → `PAID`, `balance = 0.00`; `CREDIT` → `PENDING`, `balance = total`. Un borrador tiene
  `paymentStatus: null` y `balance: "0.00"`. `PARTIAL` y `PAID` de las de crédito los mueven los cobros ([receivable-api.md](receivable-api.md)).

### Alta idempotente

`Idempotency-Key` ausente o que no es UUID → 400. La misma clave en la empresa devuelve la factura ya creada (201),
sin volver a consultar el cliente ni el catálogo, ni gastar otro número o NCF. Dos envíos simultáneos con la misma
clave: el índice único parcial `uk_invoices_company_idempotency_key` deja uno y el otro devuelve el ganador.

### Edición

Solo borradores, con su `version`. 409 si `version` no es la vigente o si la factura ya está `ISSUED` (inmutable: se
corrige con una [nota de crédito](credit-note-api.md)). 404 si no existe en la empresa o el id no es un UUID. La fila se
bloquea (`FOR UPDATE`) durante la edición.

### Errores

| Situación | HTTP |
|---|---|
| Sin `Authorization` | 401 |
| Forma, reglas, cliente inexistente/inactivo, crédito fiscal sin documento, producto inválido, `ncf` enviado, secuencia de NCF agotada/vencida | 400 |
| Sin permiso (también sin `CUSTOMERS_READ` o `PRODUCTS_READ` al escribir) | 403 |
| No existe en la empresa | 404 |
| Versión vieja o factura ya emitida | 409 (enmascarado) |
| Emitir con las facturas del mes agotadas (el motivo va en `data`; guardar borrador sí se permite, ver [subscriptions.md](subscriptions.md)) | 429 |
| Servicios dependientes caídos o lentos | 503 / 504 |

## Clientes: listado y ficha (customer-service)

Agregados para el selector de clientes de la factura (antes customer-service solo tenía el alta). Exigen
`CUSTOMERS_READ`.

| Método | Ruta | Éxito |
|---|---|---|
| `GET` | `/companies/{companyId}/customers` | 200 + `{ items, page, size, totalElements, totalPages }` |
| `GET` | `/companies/{companyId}/customers/{customerId}` | 200 + ficha (mismo cuerpo que el alta) |

Listado: `q` (≤ 100; nombre, correo o teléfono sin mayúsculas; si son solo dígitos, ignorando guiones y espacios,
también el documento), `status` (`ACTIVE`, `INACTIVE`), `sort` (`name,asc` por defecto o `createdAt,desc`), `page`,
`size`. Filas: `id, customerType, fullName, taxId, primaryPhone, paymentTerm, status, outstandingBalance` (siempre
`null`: el saldo se pide a `/receivables/customer-balances`, ver [receivable-api.md](receivable-api.md)). La búsqueda **sí** distingue acentos (no hay columna normalizada todavía).

Billing Service usa `GetCustomer` (gRPC) para validar el cliente y guardar su nombre y documento.

## Pendientes (fuera de alcance)

- Clientes: `GET .../customers/summary` y `creditTermDays`
  (el frontend usa `defaultCreditTermDays` de la configuración mientras no exista).
