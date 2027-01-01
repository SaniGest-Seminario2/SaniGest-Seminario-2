# Income and expenses: contract

The official contract is the backend's [`docs/movement-api.md`](../../../../../SaniGest-Seminario-2/docs/movement-api.md)
(SaniGest-Seminario-2), implemented in billing-service. References: `MovementGatewayController.java` and
`libraries/billing-contract/src/main/proto/movement.proto`. If anything here contradicts it, the doc takes precedence.

The screens are behind `VITE_FEATURE_MOVEMENTS=true` (on in `.env.example`). `VITE_MOCK_MOVEMENTS=false`: the
mock (`src/mocks/movements.ts`) is kept for the tests. If the contract changes, update `types/movements.ts`, the mock and these
notes in the same PR.

## Frontend notes

- **Access** (`hooks/access/movementsAccess.ts`, the only place that decides it; it only hides, the server authorizes):
  `FINANCE_READ` to view, `FINANCE_MANAGE` to record, void and attach supporting documents, and `REPORTS_EXPORT` for the CSV. "View origin" also
  requires access to that origin's module: Accounts receivable, Invoices, Accounts payable or Purchases.
- **Accounts**: the "Accounts" button (`FINANCE_MANAGE`) manages the company's catalog. The form only offers the
  active ones; the detail shows the current name.
- **Choosing the account** (`components/shared-ledger/AccountField.tsx`): shared by collections, payments, the cash register and cash transactions.
  Depending on the method, it suggests the account only if it is the only active one of its type; with several, the user chooses.
- **Old transactions**: without an account, "Not specified" is shown and, if they are cash ones without a method, "Not specified" too.
- **Filters in the URL**: `q` (sent to the API as `search`), `from`, `to`, `type`, `origin`, `method`, `category` and `page`.
- **Views**: a button switches between the list and "Cash flow by date" (`view=flow` in the URL, not sent to the API). The
  filters are only visible in the list, but they still apply in the flow, which says so.
- **Indicators and charts**: always from the `summary`; the client does not add up rows or calculate balances.
- **Balances**: they add up the accounts with a starting balance and depend only on the dates. With `null`, "No data" is shown. A
  note under the indicators says which active accounts are missing (`balanceNotes`, with `GET /money-accounts/balances`).
- **Starting balance**: it is set or corrected in "Accounts", which also shows each one's current balance.
- **Supplier payments and cash purchases**: they reach billing-service over Kafka; a newly recorded one may take a few seconds to
  appear.
- **Idempotency**: one key each time the form is opened. After a 504 the fields are locked and the only options are "Try again"
  (same body and same key) or closing: with another body, the server would return the previous transaction.
- **Export CSV**: the server builds it with the screen's filters, without the page; if it exceeds the maximum, its
  reason is shown. `shared/lib/csv.ts` is kept for sales and for the mock.
- **Voiding** (manual ones only, in the detail): it asks for the reason. A 409 (someone else got there first) or a 504 return to the
  detail, read again, with a notice. In the list it stays as "Voided" with the amount struck through.
- **Supporting document** (manual ones only): type and size are checked before uploading (`supportProblem`). Uploading and downloading have a 60 s
  deadline. The file does not go through the store: the mutation downloads it and returns `null`.
- **Bank reconciliation** (`pages/reconciliation`, route `/movements/reconciliation`): contract in
  [`docs/bank-reconciliation.md`](../../../../../SaniGest-Seminario-2/docs/bank-reconciliation.md); same flag, permissions and mock as this screen.
- **Self-contained mock**: its `REC-9xxxxx` and `PAG-9xxxxx` do not exist in other modules. It shows "Test data" and "View
  origin" disabled. Injectable date (`createMovementsHandlers({ now })`).
