# Point of sale (`/pos`)

It has no API of its own: a sale is an `ISSUED` invoice, `CASH` or `CREDIT` (sold on credit), from billing-service (the backend's `docs/invoice-api.md`), so it
inherits the NCF or e-NCF, stock, money account and cash register shift. It requires the same as creating invoices: it is used by OWNER, ADMIN,
BILLER and SELLER (counter salesperson, who also takes payments in their shift). CASHIER has no access (segregation of duties,
`docs/company-rbac.md`).

- **Scanner**: it types like a keyboard and ends with Enter. The exact code is searched first (`GET /products?code=`); if there
  is none, by text (`q`). The barcode is not unique: with several matches, the salesperson chooses.
- **Charge only with the button**: Enter in "Received" sends nothing, so that a code scanned there does not issue an invoice.
- **Final consumer**: the invoice requires a customer. The record named "Consumidor final" is used; it is created on the first sale with the
  customer import, because the import does not duplicate names.
- **No response (504)**: the sale stays locked until it is retried with the same body and the same `Idempotency-Key`.
- **Amount received and change** are not stored: they only appear on the receipt printed at the time of the sale.
- **Receipt** (`components/invoices/ReceiptModal.tsx`, `shared/lib/printReceipt.ts`): the browser prints it, without ESC/POS. It does not open the
  cash drawer or cut the paper by itself: the printer's driver decides that.
- **Selling on credit** (`CreditSaleDialog.tsx`): a `CREDIT` invoice. It requires a customer other than "Consumidor final"; quick creation uses the
  import, which does not repeat names. The debt is collected per invoice in `/cash`.
- **Account**: the last one used with each payment method is suggested (`services/pos/lastAccounts.ts`, in the browser and per company).
- **Warehouse**: only asked with two or more. The last one used is suggested (`services/pos/lastWarehouse.ts`), and only its stock can be sold.
- **Out of scope**: discounts, paying several invoices at once, several payment methods in one sale, and B14 and B15 receipts.
