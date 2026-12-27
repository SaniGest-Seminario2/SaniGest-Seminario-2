# Notas de crédito (Billing Service)

Una factura emitida no se edita ni se borra: se corrige con una **nota de crédito**, por el total o por una parte.
Acreditarla entera es la forma de anularla. Pantallas: el botón "Nota de crédito" y la lista de notas en
`/invoices/{invoiceId}`, y la ficha imprimible `/invoices/{invoiceId}/credit-notes/{creditNoteId}`.

## Reglas

- Se acreditan **cantidades** de las líneas de la factura, nunca más de lo que queda por acreditar. No hay rebajas por un
  importe libre.
- Los importes de una línea son la diferencia entre lo acreditado después y antes de la nota. Varias notas parciales suman
  exactamente lo facturado, sin restos de redondeo.
- **Saldo**: la nota baja primero el saldo pendiente. Si lo supera, el resto ya estaba cobrado y se devuelve en dinero:
  entonces `refundMethod` y `refundAccount` son obligatorios, y si no, no se admiten. No hay saldo a favor del cliente.
  No se devuelve más de lo que se cobró en dinero: lo que [retuvo](withholdings.md) el cliente no se recibió.
- **Devolución**: aparece en Ingresos y egresos como egreso, origen `CREDIT_NOTE_REFUND`
  ([movement-api.md](movement-api.md)). No entra en el arqueo de caja: si sale del cajón, regístralo también como salida del
  turno.
- **Existencias**: con `restock: true`, los productos vuelven al inventario ([stock-movements.md](stock-movements.md)). Los
  servicios se ignoran.
- **Comprobante**: serie `B04`, o `E34` si la empresa es electrónica o la factura lo era. Las series se cargan en Comprobantes.
- Una factura electrónica admite notas cuando la DGII la aceptó. Una rechazada se corrige y se reenvía.
- **E34**: se envía a la DGII como una factura ([electronic-invoicing.md](electronic-invoicing.md)). Si la rechaza, se reenvía
  con otro e-NCF; el saldo, el dinero y las existencias no se repiten.
- Las ventas, los totales de facturas y el dashboard quedan netos de notas, en la fecha de la factura. El estado de
  resultados las resta en la fecha de la nota ([report-api.md](report-api.md)). Una factura acreditada
  entera no cuenta como venta.
- No cuentan en el límite de facturas del plan y no se envían por correo.

### Plazo del ITBIS

Hasta 30 días calendario después de la fecha de la factura, la nota devuelve el precio y su ITBIS. Desde el día 31 devuelve
**solo el precio** (`itbisExcluded: true`, e `itbis` en cero en líneas y totales), como manda el Reglamento 293-11, art. 28.
Lo decide el servidor con la fecha del día; la pantalla lo avisa antes de emitir.

Una factura con ITBIS acreditada entera fuera de plazo conserva ese ITBIS como total: no queda anulada y, si era a crédito,
el cliente todavía lo debe.

### Propina y otros impuestos

La nota devuelve también la [propina y los otros impuestos](invoice-api.md#propina-y-otros-impuestos) de la factura, en proporción al
importe sin ITBIS que acredita (`taxes`, dentro de `totals.total`). Varias notas parciales suman exactamente lo facturado. El plazo de 30 días no los
afecta.

## API

| Método | Ruta | Permiso | Éxito |
|---|---|---|---|
| `GET` | `/companies/{id}/invoices/{invoiceId}/credit-notes` | `INVOICES_READ` | 200 + lista, de la primera a la última |
| `POST` | `/companies/{id}/invoices/{invoiceId}/credit-notes` | `INVOICES_CANCEL` (OWNER, ADMIN) | 201 + nota |
| `POST` | `/companies/{id}/invoices/credit-notes/{creditNoteId}/electronic/resend` | `INVOICES_RESEND` | 200 + nota |

El alta exige `Idempotency-Key: <UUID>`; repetirla devuelve la misma nota.

```json
{ "invoiceVersion": 3, "reason": "Mercancía defectuosa", "restock": true,
  "lines": [{ "line": 0, "quantity": "2" }],
  "refundMethod": "CASH", "refundAccount": "<id de la cuenta>", "refundReference": null }
```

`line` es la posición en la factura, desde 0. `reason` ≤ 500. `refundReference` es obligatoria con `TRANSFER` y `CHECK`.

Respuesta: `id, number (NC-000001), ncf, invoiceId, invoiceNumber, invoiceNcf, customerName, customerTaxId, issuerName,
issuerTaxId, issuer { legalName, address, municipality, province, email }, issueDate, reason, restocked, itbisExcluded,
lines[] { line, productName, productType, unit, quantity, unitPrice, discountPercent,
itbisRate, itbisExempt, subtotal, discount, itbis, total }, totals, taxes, refunded, refundMethod, refundAccount, refundReference,
createdBy, createdAt, electronic`.

| Situación | HTTP |
|---|---|
| Cantidad mayor que la que queda, datos de devolución que faltan o sobran, borrador, factura electrónica sin aceptar, rango agotado | 400 |
| Sin permiso | 403 |
| La factura no existe en la empresa | 404 |
| La factura cambió (`invoiceVersion`), o se reenvía una nota no rechazada | 409 |

La factura, la venta y la cuenta por cobrar traen `credited`, la suma de sus notas. Lo cobrado es
`total − credited − balance`.

## Pendientes

- Rebajas por importe, saldo a favor del cliente y notas de débito (`B03`/`E33`).
- Enviar la nota por correo al cliente.
