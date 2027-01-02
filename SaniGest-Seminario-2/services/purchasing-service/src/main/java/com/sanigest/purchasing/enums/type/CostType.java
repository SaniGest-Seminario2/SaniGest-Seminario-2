package com.sanigest.purchasing.enums.type;

import com.sanigest.purchasing.enums.category.ExpenseCategory;

/**
 * Type of goods and services purchased according to the DGII's form 606; {@link #code()} is the one the file
 * carries.
 * It is fiscal data, apart from the expense's category (which is for the company's reports).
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

    /** The usual one for each document when no other is given (same rule as the form). */
    public static CostType defaultFor(PurchaseType type, ExpenseCategory category) {
        return switch (type) {
            case PURCHASE -> COST_OF_SALES;
            case ASSET -> ASSET_ACQUISITION;
            case EXPENSE -> category == ExpenseCategory.RENT ? LEASES : WORK_SUPPLIES_SERVICES;
        };
    }
}
