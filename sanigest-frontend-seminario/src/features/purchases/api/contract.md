# Compras y gastos — contrato propuesto

> **Estado: implementado** en `purchasing-service` y el gateway (`SaniGest-Seminario-2/docs/purchase-api.md`). El
> frontend lo consume detrás de `VITE_FEATURE_PURCHASES`; el mock de MSW (`src/mocks/purchases.ts`) sigue disponible
> con `VITE_MOCK_PURCHASES=true` para trabajar sin backend. Los tipos están en `src/features/purchases/model/types.ts`.

Todas las respuestas usan el envoltorio del gateway `{ success, message, data }`. Errores de validación: `400` con
`data` = `"campo: mensaje; campo: mensaje"` (rutas como `lines[0].quantity` o `expense.amount`). Los `409` van
enmascarados por el gateway (mismo mensaje para cualquier conflicto).

**Dinero, cantidades, porcentajes y tasas son strings decimales** (`"1250.00"`, `"2.5"`, `"18.00"`), nunca números.
Las fechas de negocio son `AAAA-MM-DD` en America/Santo_Domingo.

## Endpoints

Base: `/companies/{companyId}/purchases`.

| Método | Ruta | Permiso | Respuesta |
|---|---|---|---|
| `GET` | `/` | `PURCHASES_READ` o `EXPENSES_READ` | `PurchasesPage` (solo los tipos que puede leer) |
| `GET` | `/{id}` | lectura del tipo | `PurchaseDetail` |
| `POST` | `/` | creación del tipo | `201` + `PurchaseDetail` |
| `PUT` | `/{id}` | edición del tipo actual y del nuevo | `200` + `PurchaseDetail` |

### `GET /` — listado

Parámetros (todos opcionales):

| Parámetro | Valores | Notas |
|---|---|---|
| `search` | texto ≤ 100 | Número, concepto (concepto del gasto o cualquier línea), proveedor o factura del proveedor. Sin acentos ni mayúsculas. |
| `type` | `PURCHASE` \| `EXPENSE` \| `ASSET` | |
| `status` | `PAID` \| `PENDING` \| `PARTIAL` \| `DRAFT` | Los tres primeros filtran los **registrados** por `paymentStatus`; `DRAFT`, los borradores. Sin él, todos. |
| `from`, `to` | `AAAA-MM-DD` | Sobre `documentDate`, inclusive. `from > to` → `400` (`from: Debe ser anterior o igual a to`). |
| `page`, `size` | 0..10000, 1..100 | Por defecto `0` y `20`. |
| `sort` | `-documentDate` (defecto) \| `documentDate` | Desempata por número, descendente. |

Respuesta:

```jsonc
{
  "items": [PurchaseSummary],
  "page": 0, "size": 20, "totalElements": 12, "totalPages": 1,
  "summary": { "purchases": "…", "expenses": "…", "assets": "…", "outstanding": "…", "paid": "…", "total": "…" }
}
```

`summary` se calcula sobre **todos** los registros que cumplen el filtro (no solo la página) y **excluye los
borradores**: `purchases`/`expenses`/`assets` = suma de `total` por tipo; `outstanding` = suma de `balance`;
`paid` = suma de `total − balance`; `total` = suma de `total`.

`PurchaseSummary`: `id, number` (`CMP-000123`), `concept, lineCount, supplierId, supplierName, documentDate, type,
total, balance, paymentStatus, status`. `concept` es el concepto del gasto o el nombre/descripción de la primera
línea; `lineCount` es el número de líneas (0 en gastos), para mostrar "+N".

### `GET /{id}` — detalle

`PurchaseDetail`: todo lo de escritura más `id, companyId, number, status, supplierName, lines[]` (con
`productName`, `subtotal`, `discount`, `itbis`, `total` por línea), `expense` (con `itbis` y `total`), `subtotal,
discount, itbis, total, balance, paymentStatus, version, createdAt, updatedAt`. Los opcionales sin valor son `null`.
`supplierName` y `productName` se guardan al escribir (no cambian si luego se renombra el proveedor o el producto).

### `POST /` — alta

Cabecera **`Idempotency-Key: <UUID>`** obligatoria. El cliente genera una por intento de formulario: si la misma
clave llega dos veces (doble clic, reintento tras un `504`), el servidor devuelve el registro creado la primera vez
y no crea otro. Clave ausente o que no es UUID → `400` (`Idempotency-Key: …`).

`status` del cuerpo decide el estado: `DRAFT` ("Guardar borrador") o `REGISTERED` ("Registrar operación").

### `PUT /{id}` — edición de borradores

Mismo cuerpo que el alta más `version` (bloqueo optimista). Reemplaza todo lo editable, incluido `type`. Con
`status: REGISTERED` el borrador queda registrado.

- `409` si `version` no es la actual.
- `409` si el registro ya es `REGISTERED`: **un registro es inmutable**; las correcciones serán notas de crédito o
  anulaciones (fuera de alcance).
- `404` si no existe en la empresa.

## Cuerpo de escritura

Comunes:

| Campo | Tipo | Reglas |
|---|---|---|
| `type` | `PURCHASE` \| `EXPENSE` \| `ASSET` | Obligatorio. Decide qué otros campos se admiten. |
| `supplierId` | UUID | Obligatorio. Proveedor `ACTIVE` de la empresa. |
| `documentDate` | fecha | Obligatoria. |
| `supplierInvoiceNumber` | texto ≤ 50 | Opcional. |
| `receiptType` | `CREDITO_FISCAL` \| `CONSUMO` \| `COMPRAS` \| `GASTOS_MENORES` \| `OTRO` | Obligatorio. |
| `ncf` | texto | Opcional. Si `receiptType ≠ OTRO`, formato `B` + 2 dígitos + 8 dígitos o `E` + 2 dígitos + 10 dígitos. Con `OTRO` no se envía. |
| `paymentCondition` | `CASH` \| `CREDIT` | Obligatorio. |
| `dueDate` | fecha | Obligatoria con `CREDIT` y ≥ `documentDate`. Con `CASH` no se envía. El cliente propone `documentDate + finance.defaultCreditTermDays` de la configuración. |
| `notes` | texto ≤ 1000 | Opcional. |
| `status` | `DRAFT` \| `REGISTERED` | Obligatorio. |

Por tipo (los campos de otro tipo se rechazan con `campo no permitido`):

- **`PURCHASE`**: `lines[]` (1..200) de `{ productId, quantity, unitCost, discountPercent, itbisRate }`;
  `receptionStatus` (`PENDING` \| `COMPLETE` \| `PARTIAL`); `warehouse?` (≤ 100). `productId`: producto `PRODUCT`
  `ACTIVE` del catálogo.
- **`ASSET`**: `lines[]` (1..200) de `{ description, quantity, unitCost, discountPercent, itbisRate }`
  (`description` ≤ 200); `assetCategory` (`IT_EQUIPMENT` \| `FURNITURE` \| `MACHINERY` \| `VEHICLES` \| `OTHER`).
- **`EXPENSE`**: `expense: { category, concept, amount, itbisRate }`. `category`: `ELECTRICITY` \| `RENT` \|
  `TELECOM` \| `TRANSPORT` \| `MAINTENANCE` \| `ADVERTISING` \| `PROFESSIONAL_SERVICES` \| `OTHER`; `concept`
  obligatorio ≤ 200; `amount` = importe sin ITBIS.

Valores: `quantity` > 0 con a lo sumo `general.quantityDecimals` decimales; `unitCost`/`amount` ≥ 0 con 2 decimales;
`discountPercent` 0–100 y `itbisRate` 0–100, con hasta 2 decimales.

Un borrador se valida con las mismas reglas que un registro.

## Cálculo de importes

Los totales los calcula **el servidor**; el cliente muestra una vista previa con la misma regla, en aritmética
decimal exacta (nunca coma flotante). Redondeo **HALF_UP a 2 decimales por línea**, y los totales son la suma de
los importes ya redondeados:

```
subtotal_línea  = round2(quantity × unitCost)
descuento_línea = round2(subtotal_línea × discountPercent / 100)
itbis_línea     = round2((subtotal_línea − descuento_línea) × itbisRate / 100)
total_línea     = subtotal_línea − descuento_línea + itbis_línea

subtotal = Σ subtotal_línea   discount = Σ descuento_línea   itbis = Σ itbis_línea
total    = subtotal − discount + itbis
```

Gasto: `subtotal = amount`, `discount = 0`, `itbis = round2(amount × itbisRate / 100)`.

## Pagos y saldo

`paymentStatus` y `balance` los moverá **Cuentas por pagar** (módulo futuro). Al registrar:

- `CASH` → `PAID`, `balance = 0.00`.
- `CREDIT` → `PENDING`, `balance = total`.

Un borrador tiene `paymentStatus: null` y `balance: "0.00"` (no genera obligación) y no cuenta en `summary`.

## Adjuntos

**Fuera de alcance por ahora.** La maqueta tiene "Documento de soporte" (PDF/JPG/PNG), pero no hay almacenamiento de
archivos. Cuando exista, se propone `POST /{id}/attachments` (multipart) y `GET /{id}/attachments`; la pestaña
"Documentos" de la ficha ya está reservada para eso.

## Permisos

Existen en `CompanyPermission` y el tipo decide cuál se exige: compras (`PURCHASE`) y activos (`ASSET`) usan
`PURCHASES_READ/CREATE/UPDATE`; gastos (`EXPENSE`), `EXPENSES_READ/CREATE/UPDATE`. Con los roles actuales: OWNER y
ADMIN, todo; PURCHASING_MANAGER, compras y activos; ACCOUNTANT, lee compras y activos y crea/edita gastos; VIEWER,
solo lectura. `usePurchasesAccess` aplica el mismo reparto (menú, filtro "Tipo", tipos del formulario y botón
"Editar"); el servidor autoriza cada operación. Una compra exige además `PRODUCTS_READ` (se leen los productos).

## Pendiente en el backend

1. **Cuentas por pagar**: dueño de `paymentStatus` (`PARTIAL`) y `balance`; pestaña "Pagos".
2. **Inventario**: recepciones de mercancía; pestaña "Recepciones".
3. **Almacenamiento de archivos**: documento de soporte; pestaña "Documentos".
4. Anulaciones y notas de crédito de registros (hoy son inmutables).
