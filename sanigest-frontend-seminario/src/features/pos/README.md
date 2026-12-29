# Punto de venta (`/pos`)

No tiene API propia: una venta es una factura `ISSUED`, `CASH` o `CREDIT` (fiada), de billing-service (`docs/invoice-api.md` del backend), así que
hereda NCF o e-NCF, existencias, cuenta de dinero y turno de caja. Exige lo mismo que crear facturas: lo usan OWNER, ADMIN,
BILLER y SELLER (vendedor de mostrador, que además cobra en su turno). CASHIER no entra (segregación de funciones,
`docs/company-rbac.md`).

- **Lector**: escribe como un teclado y termina en Enter. Se busca primero por código exacto (`GET /products?code=`); si no
  hay ninguno, por texto (`q`). El código de barras no es único: con varios, elige quien vende.
- **Cobrar solo con el botón**: Enter en "Recibido" no envía nada, para que un código leído ahí no emita una factura.
- **Consumidor final**: la factura exige un cliente. Se usa la ficha con ese nombre, que se crea en la primera venta con la
  importación de clientes, porque esta no duplica nombres.
- **Sin respuesta (504)**: la venta queda bloqueada hasta reintentar con el mismo cuerpo y la misma `Idempotency-Key`.
- **Recibido y cambio** no se guardan: solo salen en el recibo impreso al vender.
- **Recibo** (`features/invoices/Receipt.tsx`, `shared/lib/printReceipt.ts`): imprime el navegador, sin ESC/POS. No abre el cajón
  de dinero ni corta el papel por su cuenta: eso lo decide el controlador de la impresora.
- **Fiar** (`CreditSaleDialog.tsx`): factura `CREDIT`. Exige un cliente que no sea «Consumidor final»; el alta rápida usa la
  importación, que no repite nombres. La deuda se cobra por factura en `/cash`.
- **Cuenta**: se propone la última usada con cada medio (`model/lastAccounts.ts`, en el navegador y por empresa).
- **Fuera**: descuentos, abonar varias facturas de una vez, varios medios de pago en una venta y los comprobantes B14 y B15.
