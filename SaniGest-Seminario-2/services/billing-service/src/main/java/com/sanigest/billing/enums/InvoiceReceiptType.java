package com.sanigest.billing.enums;

/**
 * Comprobante fiscal de la factura. Decide la serie del NCF que se asigna al emitir, tradicional o electrónica. Todos menos
 * el de consumidor final exigen el RNC o la cédula del cliente.
 */
public enum InvoiceReceiptType {
    CONSUMIDOR_FINAL("B02", "E32"),
    CREDITO_FISCAL("B01", "E31"),
    /** Zonas francas, embajadas y demás acogidos a una ley de incentivo: se les factura sin ITBIS. */
    REGIMEN_ESPECIAL("B14", "E44"),
    GUBERNAMENTAL("B15", "E45");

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
        return this != CONSUMIDOR_FINAL;
    }
}
