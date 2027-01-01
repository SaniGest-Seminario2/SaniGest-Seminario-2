package com.sanigest.billing.enums.type;

/** DGII income type that each sale carries in the 607 and in the e-CF. */
public enum IncomeType {

    /** From operations (non-financial): what the company sells. */
    OPERATIONS("1"),
    FINANCIAL("2"),
    EXTRAORDINARY("3"),
    RENTAL("4"),
    /** Sale of a depreciable asset. */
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
