package com.sanigest.billing.enums.type;

/**
 * The invoice's fiscal receipt. It decides the NCF series assigned when issuing, traditional or electronic. All but the
 * final consumer one require the customer's RNC or national ID.
 */
public enum InvoiceReceiptType {
    CONSUMIDOR_FINAL("B02", "E32"),
    CREDITO_FISCAL("B01", "E31"),
    /** Free zones, embassies and others covered by an incentive law: they are invoiced without ITBIS. */
    REGIMEN_ESPECIAL("B14", "E44"),
    GUBERNAMENTAL("B15", "E45");

    private final String series;
    private final String electronicSeries;

    InvoiceReceiptType(String series, String electronicSeries) {
        this.series = series;
        this.electronicSeries = electronicSeries;
    }

    /** e-CF series if {@code electronic}; otherwise, that of the traditional NCF. */
    public String series(boolean electronic) {
        return electronic ? electronicSeries : series;
    }

    public boolean requiresCustomerTaxId() {
        return this != CONSUMIDOR_FINAL;
    }
}
