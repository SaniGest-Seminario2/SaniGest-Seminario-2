# Sales: contract

**Official contract**: the backend's `docs/sale-api.md` (SaniGest-Seminario-2). It takes precedence over this file.
References: `SaleGatewayController.java`, `libraries/billing-contract/.../sale.proto` and `CompanyRolePermissions.java`.

The screens go against billing-service (`VITE_FEATURE_SALES=true`, `VITE_MOCK_SALES=false`). `src/mocks/sales.ts`
simulates the official contract for the tests (and, with `VITE_MOCK_SALES=true`, in the browser). If the backend changes,
update `types/sales.ts`, the mock and these notes in the same PR.

- `GET /companies/{id}/sales`: issued invoices (never drafts) with `search`, `from`/`to` over `issueDate`,
  `paymentCondition`, `paymentStatus`, `customerId`, `sort` (`-issueDate`, `issueDate`, `-total`), `page` and `size`
  (≤ 100). `summary` over the whole filter: `total`, `cash`, `credit`, `count`, `averageTicket` (HALF_UP) and
  `outstanding`.
- `GET /companies/{id}/sales/{invoiceId}`: one row; 404 if it does not exist, is a draft or belongs to another company.
- Permission: `SALES_READ`.

## Frontend notes

- **Access** (`hooks/access/salesAccess.ts`): flag + `SALES_READ` for the menu (before Invoices) and the route (without it,
  "No access"). "View details" opens `/invoices/:id` only with `INVOICES_READ` and without the mock; the record shows
  "Back to sales" with the filters.
  Otherwise, "View details" opens the sale's own record (`/sales/:invoiceId`, `SaleDetailPage.tsx`): header and
  amounts in a `DetailList`, without lines, with "Back to sales" keeping the filters. Without `INVOICES_READ`, "View invoice"
  is hidden; with the mock, it appears disabled.
- **Filters in the URL**: `q` (sent to the API as `search`, with debounce), `from`, `to`, `paymentCondition`, `paymentStatus`,
  `customerId` and `page`. Without `from` or `to`, the period is the current month; the quick selector (today, this week,
  this month, last month, this year) sets both. The week runs from Monday to Sunday; the limits are calculated in
  `America/Santo_Domingo` (`services/sales/period.ts`).
- **Indicators**: always the server's `summary`; the client does not add up rows.
- **Export CSV** (`services/sales/salesCsv.ts`): goes through the pages with `size=100` up to 5,000 rows; if the filter has more,
  it warns and asks to narrow the period. `;`, UTF-8 BOM, doubled quotes and neutralized formulas (`=`, `+`, `-`, `@`
  at the start → `'`). Amounts as unformatted decimals; ISO dates.
- **Self-contained mock** (tests only or `VITE_MOCK_SALES=true`): 30 sales of its own (`FAC-95xxxx`) in the last 3 months, with repeated customers from the
  customers mock; injectable date (`createSalesHandlers({ now })`). With the mock, "Test data" is shown and there is no navigation
  to `/invoices`.

## Pending in the backend

- Export on the server (`GET /sales/export`, streamed `text/csv`), without the client's limit of 5,000 rows;
  with `REPORTS_EXPORT` or `SALES_READ`, to be decided.
