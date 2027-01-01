package com.sanigest.company.enums.type;

/**
 * Fiscal receipts (NCF) the company issues on its invoices. It only enables them: the authorized ranges and their
 * expiries are managed separately. The credit note is not chosen: it corrects any invoice. They are persisted by name, which matches the NCF's prefix.
 */
public enum FiscalReceiptType {
    /** Tax credit (requires the customer's RNC). */
    B01,
    /** Consumer. */
    B02,
    /** Special regimes. */
    B14,
    /** Governmental. */
    B15
}
