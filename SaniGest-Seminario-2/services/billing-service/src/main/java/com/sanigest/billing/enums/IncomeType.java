package com.sanigest.billing.enums;

/** Tipo de ingreso de la DGII que lleva cada venta en el 607 y en el e-CF. */
public enum IncomeType {

    /** Por operaciones (no financieros): lo que vende la empresa. */
    OPERATIONS("1"),
    FINANCIAL("2"),
    EXTRAORDINARY("3"),
    RENTAL("4"),
    /** Venta de un activo depreciable. */
    ASSET_SALE("5"),
    OTHER("6");

    private final String code;

    IncomeType(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }
}
