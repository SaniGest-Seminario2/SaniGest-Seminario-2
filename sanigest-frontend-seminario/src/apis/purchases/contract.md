# Purchases and expenses: contract

The official contract is [`SaniGest-Seminario-2/docs/purchase-api.md`](../../../../../SaniGest-Seminario-2/docs/purchase-api.md).
This file only holds the frontend's own notes.

## Frontend notes

- **Permissions**: `hooks/access/purchasesAccess.ts` derives which types the user can read, create or edit. A purchase (`PURCHASE`)
  also requires `PRODUCTS_READ`. A `type` not allowed in the URL is discarded before requesting the list, to avoid the 403.
- **Payload per type**: `services/purchases/purchaseMappers.ts#toPurchaseRequest` sends only the type's properties. It does not send `dueDate` with
  `CASH`, `ncf` with `OTRO` or an empty `discountPercent`.
- **Draft or recording**: `schemas/purchases.ts#registrationIssues` adds, only when recording, the NCF, costs greater
  than 0, a date that is not in the future and, for cash, the payment method and the account (`services/shared-ledger/cashPayment.ts`). The mock uses the same function.
- **Receipts of goods** (`PurchaseReceptions.tsx`, `ReceptionModal.tsx`): everything pending is suggested and only the
  products with a quantity are sent. After a 409 the purchase is read again and the form is rebuilt with what is left; after a 504,
  "Try again" uses the same `Idempotency-Key`.
- **Supplier notes** (`SupplierNotesTab.tsx`, `SupplierNoteModal.tsx`; [`supplier-note-api.md`](../../../../../SaniGest-Seminario-2/docs/supplier-note-api.md)):
  `services/purchases/supplierNotes.ts#notePreview` calculates the balance and the money that moves like `Purchase.applyNote`, and only asks for a method and an
  account if there is money. After a 409 the purchase is read again and what was typed is kept. The tip, the selective tax and other taxes use the same fields as the
  purchase; if they are 0, `taxes` is not sent.
- **Withholdings** ([rules](../../../../../SaniGest-Seminario-2/docs/withholdings.md)): only when recording in cash and with access to
  Accounts payable, which is who can read the rates. They are not saved in a draft.
- **Other taxes** (`TaxesFields.tsx`, `services/purchases/purchaseTaxes.ts`): the form asks how the ITBIS is used, and
  `itbisToCost` and `itbisProportional` come from there. What is hidden is not sent and, if everything is 0, neither is `taxes`.
- **400 errors**: `shared/forms/fieldPaths.ts#toFormFieldErrors` translates `lines[0].quantity` to `lines.0.quantity`
  (`useFieldArray`). What does not match a field goes to the general notice.
- **409**: the record is read again. If it is now `REGISTERED`, the user is told it cannot be edited and gets a link to the
  record. If not, the version conflict flow continues.
- **Idempotency-Key**: one UUID per form. It is kept when retrying (the "Try again" button after a 504) and is only
  renewed if the user changes the data after a 400.
- **Amounts**: the preview (`shared/lib/decimal.ts`, through `services/purchases/purchaseTotals.ts`) replicates `PurchaseCalculator`. After saving, the server's
  totals are shown.
- **Mock**: `src/mocks/purchases.ts` follows the real contract and is only used in the tests (`VITE_MOCK_PURCHASES=false` by
  default).
