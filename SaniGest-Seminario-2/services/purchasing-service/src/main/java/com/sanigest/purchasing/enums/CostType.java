package com.sanigest.purchasing.enums;

/**
 * Tipo de bienes y servicios comprados según el formato 606 de la DGII; {@link #code()} es el que lleva el archivo.
 * Es un dato fiscal, aparte de la categoría del gasto (que es para los reportes de la empresa).
 */
public enum CostType {

    PERSONNEL("01"),
    WORK_SUPPLIES_SERVICES("02"),
    LEASES("03"),
    FIXED_ASSETS("04"),
    REPRESENTATION("05"),
    OTHER_DEDUCTIONS("06"),
    FINANCIAL("07"),
    EXTRAORDINARY("08"),
    COST_OF_SALES("09"),
    ASSET_ACQUISITION("10"),
    INSURANCE("11");

    private final String code;

    CostType(String code) {
        this.code = code;
    }

    public String code() {
        return code;
    }

    /** El habitual de cada registro cuando no se indica otro (misma regla que db/purchases.sql y el formulario). */
    public static CostType defaultFor(PurchaseType type, ExpenseCategory category) {
        return switch (type) {
            case PURCHASE -> COST_OF_SALES;
            case ASSET -> ASSET_ACQUISITION;
            case EXPENSE -> category == ExpenseCategory.RENT ? LEASES : WORK_SUPPLIES_SERVICES;
        };
    }
}
