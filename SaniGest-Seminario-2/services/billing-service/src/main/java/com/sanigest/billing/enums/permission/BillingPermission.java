package com.sanigest.billing.enums.permission;

/**
 * Company Service permissions ({@code CompanyPermission}) that this service uses. The names must match
 * exactly: Company Service answers INVALID_ARGUMENT to an unknown name. The role → permission matrix lives there,
 * never here.
 * <p>
 * There is no {@code INVOICES_UPDATE}: editing a draft requires {@code INVOICES_CREATE} (whoever can create it can correct it before
 * issuing). {@code INVOICES_CANCEL} allows issuing credit notes: cancelling an invoice means crediting it in full. Quotes use the
 * first two: whoever invoices is whoever quotes.
 * <p>
 * Accounts receivable: {@code RECEIVABLES_READ} (list and record), {@code PAYMENTS_READ} (collection history) and
 * {@code PAYMENTS_CREATE} (recording a collection). {@code RECEIVABLES_MANAGE}: importing and deleting opening balances.
 * <p>
 * Sales: {@code SALES_READ} (querying the issued invoices).
 * <p>
 * Cash register: operating one's own shift (open, close and collect) requires {@code PAYMENTS_CREATE}; {@code CASH_SESSIONS_READ}
 * allows seeing every cashier's shifts (without it, only one's own).
 * <p>
 * Income and expenses: {@code FINANCE_READ} (list and detail) and {@code FINANCE_MANAGE} (recording, voiding and attaching a manual
 * movement's supporting document). {@code REPORTS_EXPORT}, besides the first one, to export them.
 * {@code PURCHASES_CREATE}, {@code EXPENSES_CREATE} and {@code PAYABLES_MANAGE} belong to Purchasing Service: here they only allow
 * querying the money accounts.
 * <p>
 * Formats 607 and 608: {@code REPORTS_READ}, {@code INVOICES_READ} and {@code PAYMENTS_READ}; the files, also
 * {@code REPORTS_EXPORT}.
 * <p>
 * {@code PRICES_OVERRIDE}: besides {@code INVOICES_CREATE}, to set the price of a line by hand.
 * <p>
 * Receipt ranges: {@code COMPANY_SETTINGS_READ} and {@code COMPANY_SETTINGS_UPDATE}, like the rest of the fiscal settings.
 * <p>
 * {@code PRODUCTS_UPDATE} belongs to Catalog Service: here it only allows asking whether a document mentions an item.
 * <p>
 * {@code DGII_MODULES}: besides the others, in the formats, the IT-1 and the receipt ranges. Only Dominican companies have it.
 */
public enum BillingPermission {
    INVOICES_READ, INVOICES_CREATE, INVOICES_CANCEL, INVOICES_RESEND, PRICES_OVERRIDE, SALES_READ, RECEIVABLES_READ, RECEIVABLES_MANAGE, PAYMENTS_READ, PAYMENTS_CREATE,
    CASH_SESSIONS_READ,
    FINANCE_READ, FINANCE_MANAGE, PURCHASES_CREATE, EXPENSES_CREATE, PAYABLES_MANAGE, REPORTS_READ, REPORTS_EXPORT, COMPANY_SETTINGS_READ, COMPANY_SETTINGS_UPDATE,
    DGII_MODULES, PRODUCTS_UPDATE
}
