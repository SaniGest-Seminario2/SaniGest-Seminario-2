package com.sanigest.customer.enums;

/**
 * Comprobante fiscal (NCF) que se le emite habitualmente al cliente. Es una preferencia para precargar la factura;
 * la serie y el número los asigna facturación.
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

    /** B01, B14 y B15 identifican al adquiriente ante la DGII: sin RNC/cédula no se pueden emitir. */
    public boolean requiresTaxId() {
        return requiresTaxId;
    }
}
