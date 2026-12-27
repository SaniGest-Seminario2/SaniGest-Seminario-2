# Notas de crédito y débito de proveedores (Purchasing Service)

Una compra, un gasto o un activo registrado no se edita. Lo que lo cambia es la nota que envía el proveedor: una de
**crédito** lo rebaja (descuento, devolución, error) y una de **débito** lo encarece. Se registra en la pestaña "Notas del
proveedor" de `/purchases/{purchaseId}`. Las que emite la empresa a sus clientes son otra cosa:
[credit-note-api.md](credit-note-api.md).

## Reglas

- Solo sobre un registro (`REGISTERED`) **con NCF**: la nota modifica un comprobante.
- `CREDIT` lleva un NCF `B04` o `E34`; `DEBIT`, `B03` o `E33`. Un proveedor no repite un NCF en la empresa.
- Los importes son los **que trae el documento**: bienes, servicios (ambos sin ITBIS) e ITBIS. El total lo suma el servidor.
  - El ITBIS no puede superar el 18 % del importe, con RD$1 de margen por el redondeo del proveedor.
  - Selectivo, otros impuestos y propina legal (`taxes`) van aparte y se suman al total. El [606](tax-report-606.md) los pide
    por separado. Las notas anteriores a separarlos los llevan dentro de bienes o servicios y se quedan así, con `taxes` en 0.
  - Una de crédito no supera lo que queda de la operación: ni en total, ni en ITBIS, ni en cada uno de esos impuestos.
- La fecha no es anterior a la del documento, posterior a hoy ni de un [mes cerrado](month-close.md).
- La nota es inmutable y lleva su número por empresa (`NPR-000001`).

| Nota | Registro a crédito | Registro de contado |
|---|---|---|
| `CREDIT` | Baja el saldo. Lo que lo supere ya estaba pagado: el proveedor lo devuelve | El proveedor devuelve todo |
| `DEBIT` | Sube el saldo | Se paga en el momento |

- **Dinero** (`settled`): si la nota lo mueve, `paymentMethod` y `paymentAccount` son obligatorios; si no, no se admiten. Va a
  Ingresos y egresos con origen `SUPPLIER_NOTE` ([movement-api.md](movement-api.md)). No hay saldo a favor con el proveedor.
  Nunca devuelve más de lo que recibió: lo [retenido](withholdings.md) lo tiene la DGII.
- **Mercancía devuelta** (`returned`): opcional y solo en una de crédito de una compra. No supera lo recibido menos lo ya
  devuelto, y sale de las existencias ([stock-movements.md](stock-movements.md)). No vuelve a quedar pendiente de recibir.
- **Reportes**: los totales de compras y el tablero quedan netos en la fecha de la compra. En el estado de resultados, la nota
  de un gasto cuenta en **su propia** fecha ([report-api.md](report-api.md)).
- El importe de la factura no cambia: la ficha trae aparte `credited` y `debited`. Lo pagado es
  `total + debited − credited − balance`.

## API

| Método | Ruta | Permiso | Éxito |
|---|---|---|---|
| `GET` | `/companies/{id}/purchases/{purchaseId}/supplier-notes` | el de lectura del tipo | 200 + notas y lo que se puede devolver |
| `POST` | `/companies/{id}/purchases/{purchaseId}/supplier-notes` | el de edición del tipo | 201 + nota |

Los permisos por tipo son los de [purchase-api.md](purchase-api.md#permisos-por-tipo). El alta exige
`Idempotency-Key: <UUID>`; repetirla devuelve la misma nota.

```json
{ "kind": "CREDIT", "ncf": "B0400000001", "noteDate": "2026-12-20", "reason": "Mercancía dañada",
  "goodsAmount": "750.00", "servicesAmount": "0.00", "itbis": "135.00",
  "taxes": { "selectiveTax": "0.00", "otherTaxes": "0.00", "legalTip": "0.00" },
  "returned": [{ "productId": "…", "quantity": "3" }],
  "paymentMethod": "TRANSFER", "paymentAccount": "<id de la cuenta>", "paymentReference": "TRX-9",
  "purchaseVersion": 2 }
```

`goodsAmount`, `servicesAmount`, `itbis`, `taxes` y cada uno de sus campos valen 0 si faltan; la suma de los dos primeros es mayor que 0. `reason` ≤ 500.
`paymentReference` es obligatoria con `TRANSFER` y `CHECK`.

`GET`: `{ purchaseId, purchaseVersion, notes[], returnable[] { productId, productName, quantity } }`. Cada nota: `id, number,
kind, ncf, noteDate, reason, goodsAmount, servicesAmount, itbis, taxes, total, settled, paymentMethod, paymentAccount,
paymentReference, returned[] { productId, productName, quantity }, createdBy, createdAt`.

| Situación | HTTP |
|---|---|
| Borrador, sin NCF, importes que no caben, NCF repetido, datos de pago que faltan o sobran, devolución mayor que lo recibido | 400 |
| Sin el permiso del tipo | 403 |
| El registro no existe en la empresa | 404 |
| La operación cambió (`purchaseVersion`) | 409 |

La compra se bloquea (`FOR UPDATE`): una nota y un pago simultáneos no pueden usar el mismo saldo.

## Eventos

Todos salen por el outbox, en la transacción de la nota:

| Evento | Topic | Para |
|---|---|---|
| `purchasing.supplier-note.recorded` | `purchasing.purchases.v1` | Analytics ([analytics-events.md](analytics-events.md)) |
| `purchasing.supplier-note.settled`, solo si movió dinero | `purchasing.supplier-payments.v1` | Billing |
| `inventory.stock.movement` `OUT`, solo si hubo devolución | `inventory.stock-movements.v1` | Catalog |

Desplegar Analytics y Billing antes que Purchasing: una versión anterior aparta los dos primeros sin aplicarlos.

## Pendientes

- El costo promedio de un producto no cambia con una nota: trae un importe, no a qué productos corresponde.
- Anular una nota registrada por error.
- Crear la nota desde un `E34` o `E33` recibido ([received-invoice-api.md](received-invoice-api.md) solo recibe facturas).
