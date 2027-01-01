# Accounts receivable and payments: contract

**Official contract**: the backend's `docs/receivable-api.md` (SaniGest-Seminario-2). It takes precedence over this file.
References: `ReceivableGatewayController.java`, `libraries/billing-contract/.../receivable.proto` and
`CompanyRolePermissions.java`.

The screens go against billing-service (`VITE_FEATURE_RECEIVABLES=true`, `VITE_MOCK_RECEIVABLES=false`).
`src/mocks/receivables.ts` simulates the official contract for the tests (and, with `VITE_MOCK_RECEIVABLES=true`, in the
browser). If the backend changes, update `types/receivables.ts`, the mock and these notes in the same PR.

## Frontend notes

- **Access** (`hooks/access/receivablesAccess.ts`): flag + `RECEIVABLES_READ` for the screen and the menu; `PAYMENTS_READ` for
  the history; `PAYMENTS_CREATE` (OWNER, ADMIN, CASHIER, SELLER) for "Record payment", and only with a balance > 0. Without
  `PAYMENTS_READ` the backend sends `payments: []`: the screen decides by the permission (it says there is no access to the payment
  history), never by the empty list. The links to `/invoices/:id` require `INVOICES_READ`.
- **"Today" is defined by the server** (`America/Santo_Domingo`): `daysOverdue`, overdue and the aging ranges are shown as they arrive.
  The local aging calculation (`services/receivables/aging.ts`) is only used by the mock. The client only calculates today in that zone for
  the default value and the maximum of the payment's "Date" (`shared/lib/businessDate.ts#todayIso`).
- **List**: the search is `q` in the URL and `search` in the API; `status`, `aging`, `includePaid`, `customerId`,
  `from` and `to` in the URL. `includePaid=true` is only sent without `status`. `sort` is not sent (`dueDate`). Clicking a
  range applies that `aging` (another click removes it).
- **Aging by customer** (`/receivables/by-customer`, `shared-ledger/AgingReportView.tsx`): each amount opens the list with that
  customer and that range. "Export CSV" requires `REPORTS_EXPORT`, goes through the pages and carries the `asOf` date in the name.
- **POST body** (`schemas/receivables.ts#toPaymentRequest`): only `amount, paymentDate, method, account, reference, notes,
  invoiceVersion` and, if the customer withheld, `isrWithheld` and `itbisWithheld` ([rules](../../../../../SaniGest-Seminario-2/docs/withholdings.md)); empty `reference` and
  `notes` go as `null`. If the whole amount is a withholding, method and account are neither asked for nor sent.
- **POST response** `{ payment, balance, paymentStatus, invoiceVersion }`: it updates the cached detail
  (`api/receivablesApi.ts#applyPayment`) and `Receivable` (list and `summary`), `Invoice` (record and list
  of invoices) and `Customer` are invalidated.
- **Idempotency** (`RegisterPaymentModal.tsx`): one `Idempotency-Key` each time the modal is opened. 504 → "Try again" with
  the same key. 409 → a new key and the detail is read again: if it is now `PAID`, the modal closes saying the
  invoice is already paid; if not, it says the invoice changed and the balance must be checked, with the typed amount intact and revalidated
  against the new balance. 400 → the key is renewed if the body changes.
- **Opening balances** (`openingBalance`): they are imported in `/receivables/import` with `RECEIVABLES_MANAGE` and `CUSTOMERS_READ` (`services/receivables/receivableImport.ts`,
  common columns and rules in `services/shared-ledger/openingBalance.ts`). They do not link to an invoice and are deleted from their record as long as they
  have no payments.
- **Payment reminder** (`SendReminder.tsx`): requires `RECEIVABLES_MANAGE` and `CUSTOMERS_READ`, and a balance > 0. One a day per account: the button is
  disabled if `lastReminderOn` is today. The server checks the Pro plan and the customer's email; its reason (400) is shown in the dialog.
- **Automatic reminders** (`AutomaticReminders.tsx`, in the list): requires `RECEIVABLES_MANAGE`. `GET`/`PUT /receivables/reminder-schedule`; the
  `PUT` sends the full list of days. Without the plan (`included: false`) days can only be removed.
- **404** of the detail (it does not exist, is a draft, is a cash one or belongs to another company): "Not an account receivable", with "View invoice"
  if the id exists in invoicing.
- **Self-contained mock**: its own `FAC-9xxxxx` invoices (they do not exist in billing-service) and the mock's customers. With the mock
  active, "Test data" is shown and the links to invoices are disabled. Injectable date
  (`createReceivablesHandlers({ now })`).

## Pending in the backend

- Voiding a payment.
