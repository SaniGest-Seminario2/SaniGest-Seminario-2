# API de cotizaciones (Billing Service)

Pantallas del frontend, dentro de Facturación: `/invoices/quotes` (listado), `/invoices/quotes/new`,
`/invoices/quotes/{id}` (ficha e impresión) y `/invoices/quotes/{id}/edit`.

Una cotización ofrece precios a un cliente hasta una fecha. No es un documento fiscal: no tiene NCF, no mueve existencias
ni dinero, no aparece en ventas ni reportes y no cuenta para el límite de facturas del plan.

## Reglas

- **Precio**: el del catálogo al guardar, como en una factura; para rebajarlo está el descuento por línea. Editarla toma
  los precios de ese día y actualiza `issueDate`.
- **Validez**: `validUntil` es el último día en que se respeta. Después el estado es `EXPIRED`, que se calcula al leer (en
  la base sigue `OPEN`). Una vencida no se factura hasta editarla con otra fecha.
- **Conversión**: crea un **borrador** de factura con las mismas líneas, precios y observaciones, y marca la cotización
  `INVOICED` en la misma transacción. El borrador nace de contado, con fecha de hoy y crédito fiscal si el cliente tiene
  RNC o cédula; quien factura lo ajusta y lo emite.
- **El precio cotizado se respeta** al editar y emitir ese borrador, aunque el catálogo haya cambiado y aunque la validez
  termine entretanto. Un producto que se agregue después usa el precio del catálogo.
- Emitir comprueba lo de siempre: cliente y productos activos, existencias, mes abierto y límite del plan.
- Una cotización sale en una sola factura (bloqueo de fila e índice único `uk_invoices_quote`). Facturada no se cambia, ni
  aunque la factura se anule después.
- **Número**: el prefijo de Configuración, "Prefijo cotizaciones" (`COT-` por defecto), más un correlativo por empresa.
  Cambiar el prefijo no renumera las anteriores ni reinicia el correlativo.

| De | A | Cómo |
|---|---|---|
| `OPEN`, `EXPIRED` | `OPEN` | Editar |
| `OPEN`, `EXPIRED` | `REJECTED` | El cliente no aceptó |
| `REJECTED` | `OPEN` o `EXPIRED` | Reabrir (según su validez) |
| `OPEN` | `INVOICED` | Convertir en factura |

## Permisos

Los de facturas, sin permisos nuevos: `INVOICES_READ` para consultar e `INVOICES_CREATE` para todo lo demás. Guardar exige
además `CUSTOMERS_READ` y `PRODUCTS_READ`. Ver [company-rbac.md](company-rbac.md).

## Endpoints

Base: `/companies/{companyId}/quotes`. Respuestas con el envoltorio `{ success, message, data }`.

| Método | Ruta | Cuerpo | Éxito |
|---|---|---|---|
| `GET` | `/?search=&status=&page=&size=` | | 200 + página, de la más reciente a la más antigua |
| `GET` | `/{quoteId}` | | 200 + ficha |
| `POST` | `/` (cabecera `Idempotency-Key: <UUID>`) | `customerId`, `validUntil`, `notes?`, `lines` | 201 + ficha |
| `PUT` | `/{quoteId}` | El del alta + `version` | 200 + ficha |
| `PUT` | `/{quoteId}/status` | `status` (`REJECTED` u `OPEN`), `version` | 200 + ficha |
| `POST` | `/{quoteId}/invoice` | `version` | 200 + ficha, con `invoice: { id, number }` |

- `lines` y los importes son los de [invoice-api.md](invoice-api.md#cuerpo-de-escritura). `validUntil` es hoy o después
  (400 en `validUntil`).
- Repetir `POST /{quoteId}/invoice` tras un 504 devuelve la factura ya creada.
- 409 si `version` no es la vigente o el estado no admite la operación.
- La ficha de la factura trae `quote: { id, number }`, o `null` si no salió de una cotización.

## Dónde está

- Contrato: `libraries/billing-contract/src/main/proto/quote.proto`; cliente: `libraries/grpc-communication/.../billing/QuoteServiceClient`.
- billing-service: `QuoteFacade` (permisos, cliente y catálogo) → `QuoteService` (transacción) → `Quote`. Tablas `quotes`,
  `quote_lines` y `quote_sequences` (`db/quotes.sql`).
- El prefijo llega de Company Service en `GetInvoiceSender` (`quote_prefix`).

## Pendiente

- Enviar la cotización por correo (hoy se imprime o se guarda como PDF desde el navegador).
