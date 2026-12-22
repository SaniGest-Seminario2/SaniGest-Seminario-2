package com.sanigest.billing.enums;

/**
 * Comprobante fiscal de la factura. Decide la serie del NCF que se asigna al emitir: {@code B01} (crédito fiscal, exige
 * RNC o cédula del cliente) o {@code B02} (consumidor final).
 */
public enum InvoiceReceiptType {
    CONSUMIDOR_FINAL("B02"),
    CREDITO_FISCAL("B01");

    private final String series;

    InvoiceReceiptType(String series) {
        this.series = series;
    }

    public String series() {
        return series;
    }

    public boolean requiresCustomerTaxId() {
        return this == CREDITO_FISCAL;
    }
}
