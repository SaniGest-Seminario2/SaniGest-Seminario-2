# API de reportes financieros

Los formatos de la DGII tienen sus propios documentos: [606](tax-report-606.md),
[607 y 608](tax-report-607-608.md) e [IT-1](tax-report-it1.md).

Pantalla del frontend: `/reports` (Estado de resultados y Flujo de efectivo). El gateway arma cada reporte; no hay un
servicio propio.

```
Frontend ─REST─▶ Gateway ─┬─ gRPC GetIncomeStatement ─▶ Analytics Service (ventas, costo y gastos)
                          └─ gRPC GetCashFlow ────────▶ Billing Service   (entradas y salidas de dinero)
```

- **Permisos:** el estado de resultados exige `REPORTS_READ` (Analytics) y `FINANCE_READ` (Billing); el flujo de efectivo,
  `FINANCE_READ`. La pantalla pide los dos. Los tienen OWNER, ADMIN, ACCOUNTANT y VIEWER ([company-rbac.md](company-rbac.md)).
  El CSV lo genera el frontend y exige `REPORTS_EXPORT`. No depende del plan.
- Si falla cualquiera de los dos servicios, la respuesta es ese error: nunca un reporte a medias.
- **Consistencia eventual e histórico:** como la analítica ([analytics-api.md](analytics-api.md)). Las ventas y compras
  anteriores a la activación de los eventos no están en el estado de resultados.

## Rutas

`GET`, header `Authorization: Bearer <token>`, respuesta `{ success, message, data }`. `from` y `to` (`AAAA-MM-DD`,
inclusivas) son **obligatorias**. El estado de resultados admite hasta 366 días. Dinero como texto decimal, sin signo salvo
las utilidades, los `net` y los saldos, que pueden ser negativos.

### `GET /companies/{companyId}/reports/income-statement`

```json
{
  "range": { "from": "2026-12-01", "to": "2026-12-31" },
  "sales": "7500.00", "discounts": "600.00", "netSales": "6900.00",
  "costOfSales": "450.00", "grossProfit": "6450.00",
  "expenses": [{ "category": "RENT", "total": "1400.00" }], "totalExpenses": "1400.00",
  "operatingProfit": "5050.00",
  "otherIncome": [{ "category": "Intereses bancarios", "total": "5.00" }], "totalOtherIncome": "5.00",
  "otherExpenses": [{ "category": "Comisiones bancarias", "total": "20.50" }], "totalOtherExpenses": "20.50",
  "profitBeforeTax": "5034.50",
  "uncosted": { "sales": "1800.00", "products": 1 }
}
```

Es **devengado** y **sin ITBIS**: cuenta la factura y la compra en su fecha, se hayan cobrado o pagado o no.

| Línea | De dónde sale |
|---|---|
| Ventas y descuentos | Facturas emitidas por `issueDate`, menos las notas de crédito por **su propia** fecha |
| Costo de ventas | Cantidad vendida × costo promedio (abajo) |
| Gastos operativos | Compras de tipo `EXPENSE` por fecha del documento, con las [notas del proveedor](supplier-note-api.md) por **su propia** fecha; `category` es el código de compras |
| Otros ingresos y egresos | Movimientos manuales de operación (tabla del flujo), por su fecha |

- **Costo de un producto vendido:** promedio ponderado de su existencia inicial, al costo de su ficha, y de todo lo comprado **hasta el
  día de la venta**, con descuento y sin el ITBIS que se recupera. Una compra posterior no cambia el costo de ventas anteriores.
- Si no tenía existencia inicial y se vendió antes de su primera compra, se usa el costo de esa compra; si nunca se compró, el de su
  ficha.
- **Nota de crédito:** resta la venta y el costo con que se vendió en la fecha de la nota, no en la de la factura: un mes
  cerrado no cambia ([month-close.md](month-close.md)). Un mes con más devoluciones que ventas puede salir negativo.
- **Sin costo conocido** (`uncosted`): productos vendidos que nunca se compraron y tienen costo 0 en su ficha. Su venta cuenta y su costo
  no, así que la utilidad queda sobrestimada. Los servicios no llevan costo y no entran aquí.

Criterios por defecto (los reportes de gestión no tienen formato de la DGII):

- El ITBIS de compras y gastos no es costo ni gasto, salvo la parte registrada como llevada al costo. El sujeto a proporcionalidad
  tampoco cuenta. El selectivo, los otros impuestos y la propina legal de una factura sí son costo o gasto.
- Una nota de crédito resta en su propia fecha, no en la de su factura.
- La nota de un proveedor cambia el gasto en su propia fecha, no en la de su factura. La de una compra de mercancía no cambia
  el costo de los productos.
- Los activos no son gasto y no se calcula depreciación.
- La amortización de préstamos no es gasto. Sus intereses solo aparecen si se registran aparte, en "Otros egresos".
- "Pago de impuestos" no es gasto: entrega a la DGII lo retenido o el ITBIS cobrado, que no son dinero de la empresa.
- No se calcula el impuesto sobre la renta: el resultado es antes de impuestos.

### `GET /companies/{companyId}/reports/cash-flow`

```json
{
  "range": { "from": "2026-12-01", "to": "2026-12-31" },
  "operating": {
    "income": [{ "category": "Cobros de clientes", "total": "300.00" }],
    "expense": [{ "category": "Alquiler", "total": "1120.00" }],
    "totalIncome": "300.00", "totalExpense": "1120.00", "net": "-820.00"
  },
  "investing": { "income": [], "expense": [], "totalIncome": "0.00", "totalExpense": "0.00", "net": "0.00" },
  "financing": { "income": [], "expense": [], "totalIncome": "0.00", "totalExpense": "0.00", "net": "0.00" },
  "net": "-820.00",
  "openingBalance": "1000.00", "closingBalance": "180.00"
}
```

Método directo: los movimientos de [movement-api.md](movement-api.md), con ITBIS, sin transferencias internas ni anulados.

| Sección | Categorías |
|---|---|
| `operating` | Todas las demás: cobros, ventas de contado, mercancía, gastos, devoluciones, "Intereses bancarios", "Otros ingresos", "Comisiones bancarias", "Pago de impuestos", "Otros egresos" |
| `investing` | Compras de activos: "Equipos informáticos", "Mobiliario", "Maquinaria", "Vehículos", "Otros activos"; y lo que devuelve su proveedor: "Devoluciones de activos" |
| `financing` | "Aportación de socios", "Préstamo recibido", "Retiro de socios", "Amortización de préstamo" |

- La clasificación está en `CashFlowPolicy` (billing-service). Una categoría nueva hay que agregarla ahí.
- `openingBalance` y `closingBalance` suman las cuentas con saldo en el período; `null` si ninguna lo tiene. Su diferencia
  puede no ser `net`: un movimiento sin cuenta, o de una cuenta sin saldo de partida, está en el flujo y no en los saldos.

## Errores

| HTTP | Cuándo |
|---|---|
| 400 | falta `from` o `to`, empresa inválida (gateway), o fechas y rango inválidos (servicio, con el motivo en `data`) |
| 401 | sin token o token inválido |
| 403 | falta alguno de los permisos |
| 503 | Analytics, Billing o Company Service no disponibles |
