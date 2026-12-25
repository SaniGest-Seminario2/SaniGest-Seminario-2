# Ventas: contrato

**Contrato oficial**: `docs/sale-api.md` del backend (SaniGest-Seminario-2). Manda sobre este archivo.
Referencias: `SaleGatewayController.java`, `libraries/billing-contract/.../sale.proto` y `CompanyRolePermissions.java`.

Las pantallas van contra billing-service (`VITE_FEATURE_SALES=true`, `VITE_MOCK_SALES=false`). `src/mocks/sales.ts`
simula el contrato oficial para los tests (y, con `VITE_MOCK_SALES=true`, en el navegador). Si el backend cambia,
actualizar `model/types.ts`, el mock y estas notas en el mismo PR.

- `GET /companies/{id}/sales`: facturas emitidas (nunca borradores) con `search`, `from`/`to` sobre `issueDate`,
  `paymentCondition`, `paymentStatus`, `customerId`, `sort` (`-issueDate`, `issueDate`, `-total`), `page` y `size`
  (≤ 100). `summary` sobre todo el filtro: `total`, `cash`, `credit`, `count`, `averageTicket` (HALF_UP) y
  `outstanding`.
- `GET /companies/{id}/sales/{invoiceId}`: una fila; 404 si no existe, es borrador o de otra empresa.
- Permiso: `SALES_READ`.

## Notas del frontend

- **Acceso** (`model/salesAccess.ts`): flag + `SALES_READ` para el menú (antes de Facturación) y la ruta (sin él,
  "Sin acceso"). "Ver detalle" abre `/invoices/:id` solo con `INVOICES_READ` y sin el mock; la ficha muestra
  "Volver a ventas" con los filtros.
  Si no, "Ver detalle" abre la ficha propia de la venta (`/sales/:invoiceId`, `SaleDetailPage.tsx`): cabecera e
  importes en `DetailList`, sin líneas, con "Volver a ventas" conservando los filtros. Sin `INVOICES_READ`, "Ver factura"
  se oculta; con el mock, aparece deshabilitado.
- **Filtros en la URL**: `q` (al API como `search`, con debounce), `from`, `to`, `paymentCondition`, `paymentStatus`,
  `customerId` y `page`. Sin `from` ni `to`, el período es el mes en curso; el selector rápido (Hoy, Esta semana,
  Este mes, Mes anterior, Este año) escribe ambos. La semana va de lunes a domingo; los límites se calculan en
  `America/Santo_Domingo` (`model/period.ts`).
- **Indicadores**: siempre el `summary` del servidor; el cliente no suma filas.
- **Exportar CSV** (`model/csv.ts`): recorre las páginas con `size=100` hasta 5.000 filas; si el filtro tiene más,
  avisa y pide acotar el período. `;`, BOM UTF-8, comillas duplicadas y fórmulas neutralizadas (`=`, `+`, `-`, `@`
  al inicio → `'`). Importes como decimales sin formato; fechas ISO.
- **Mock autónomo** (solo tests o `VITE_MOCK_SALES=true`): 30 ventas propias (`FAC-95xxxx`) en los últimos 3 meses, con clientes repetidos del mock de
  clientes; fecha inyectable (`createSalesHandlers({ now })`). Con el mock se muestra "Datos de prueba" y no se navega
  a `/invoices`.

## Pendiente en el backend

- Exportación en el servidor (`GET /sales/export`, `text/csv` en streaming), sin el tope de 5.000 filas del cliente;
  con `REPORTS_EXPORT` o `SALES_READ`, a decidir.
