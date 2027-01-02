package com.sanigest.customer.enums.type;

/**
 * Fiscal receipt (NCF) usually issued to the customer. It is a preference to prefill the invoice; invoicing
 * assigns the series and the number.
 */
public enum FiscalReceiptType {
    FINAL_CONSUMER("B02", false),
    TAX_CREDIT("B01", true),
    SPECIAL_REGIME("B14", true),
    GOVERNMENTAL("B15", true);

    private final String series;
    private final boolean requiresTaxId;

    FiscalReceiptType(String series, boolean requiresTaxId) {
        this.series = series;
        this.requiresTaxId = requiresTaxId;
    }

    public String series() {
        return series;
    }

    /** B01, B14 and B15 identify the buyer to the DGII: they cannot be issued without an RNC/national ID. */
    public boolean requiresTaxId() {
        return requiresTaxId;
    }
}
