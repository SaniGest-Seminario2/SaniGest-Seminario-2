# Facturas electrónicas recibidas de proveedores

Bandeja de los e-CF de crédito fiscal (E31) que los proveedores emiten a la empresa: responderlos (la "aprobación comercial" de la
DGII) y registrar la compra sin volver a escribir los datos. Pantallas: `/purchases/received` y `/purchases/received/{id}`.

Hoy solo existe el proveedor **simulado** (`ECF_PROVIDER=simulated`, local y dev): no se recibe ni se envía nada. Con `none` la
bandeja está vacía y lo dice.

## Endpoints

Base: `/companies/{companyId}/received-invoices`. El gateway valida la forma; Purchasing Service autoriza y aplica las reglas.

| Método | Ruta | Permiso | Éxito |
|---|---|---|---|
| `GET` | `/?status=&search=&page=&size=` | `PURCHASES_READ` | 200 + página, con `available` y `simulated` |
| `GET` | `/{id}` | `PURCHASES_READ` | 200 + factura |
| `POST` | `/{id}/response` `{ decision, reason? }` | `PURCHASES_CREATE` | 200 + factura |
| `POST` | `/simulation` `{ supplierId? }` | `PURCHASES_CREATE` | 201 + factura; 404 sin el proveedor simulado |

- `search`: nombre, RNC o e-NCF. `status`: `PENDING`, `APPROVED`, `REJECTED`. Las más recientes primero.
- Factura: `id, issuerTaxId, issuerName, ncf, issueDate, paymentCondition, dueDate, subtotal, discount, itbis, total, receivedAt,
  status, reason, respondedBy, respondedAt, responseSent, supplierId, purchase, lines`. Los importes son los del documento. En el
  listado `lines` viene vacío.
- `decision`: `APPROVED` o `REJECTED`; `reason` (≤ 250) es obligatorio al rechazar y no se admite al aprobar.
- `simulation` sin `supplierId` inventa un emisor que no está registrado, para probar ese camino.

## Reglas

- Se responde una sola vez: después, 409. Lo que ya está registrado no se rechaza (400).
- La respuesta se comunica al proveedor y a la DGII en segundo plano; `responseSent` dice si ya salió. Un fallo se reintenta al
  minuto.
- Aprobar **no** registra la compra, y se puede registrar sin haber aprobado.
- La misma factura (emisor y e-NCF) solo entra una vez por empresa.

## Relación con proveedores y compras

No se guarda ningún enlace: se calcula al leer.

- `supplierId`: el proveedor de la empresa con el RNC o la cédula del emisor.
- `purchase`: la compra, el gasto o el activo de ese proveedor con el mismo e-NCF, borradores incluidos. Por eso también reconoce lo
  que se registró a mano.

"Registrar compra" abre `/purchases/new?received={id}`: el alta normal ([purchase-api.md](purchase-api.md)) con los datos de la
factura. En una compra falta elegir el producto de cada línea, porque el proveedor usa sus propias descripciones; en un gasto las
líneas se resumen en un importe. Si el total no coincide con el de la factura, el formulario lo avisa.

## Conectar un proveedor real

Implementar `ReceivedInvoiceProvider`, elegirlo en `ElectronicReceptionConfig` y entregar cada documento con
`ReceivedInvoiceService.receive(companyId, document)`. `respond` debe ser idempotente por factura.

Responder es opcional para la DGII y sus guías no fijan un plazo: sin respuesta, el e-CF se considera aceptado cuando se reporta en el
606 (preguntas frecuentes, 2.1.6).

## Pendientes

- Leer la propina legal, el selectivo y los otros impuestos del e-CF: hoy se escriben a mano en el alta.
- Notas de crédito y débito de proveedores (E33 y E34).
- Aviso al llegar una factura, y conservar el XML original.
