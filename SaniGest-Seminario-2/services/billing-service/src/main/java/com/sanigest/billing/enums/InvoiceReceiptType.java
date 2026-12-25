package com.sanigest.billing.enums;

/**
 * Comprobante fiscal de la factura. Decide la serie del NCF que se asigna al emitir: {@code B01} (crédito fiscal, exige
 * RNC o cédula del cliente) o {@code B02} (consumidor final). Con facturación
 * electrónica, {@code E31} y {@code E32}.
 */
public enum InvoiceReceiptType {
    CONSUMIDOR_FINAL("B02", "E32"),
    CREDITO_FISCAL("B01", "E31");

    private final String series;
    private final String electronicSeries;

    InvoiceReceiptType(String series, String electronicSeries) {
        this.series = series;
        this.electronicSeries = electronicSeries;
    }

    /** Serie del e-CF si {@code electronic}; si no, la del NCF tradicional. */
    public String series(boolean electronic) {
        return electronic ? electronicSeries : series;
    }

    public boolean requiresCustomerTaxId() {
        return this == CREDITO_FISCAL;
    }
}
