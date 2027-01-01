package com.sanigest.billing.enums.type;

/** Tax that a {@code TAX_PAYMENT} movement pays: the ITBIS (IT-1), what was withheld (IR-17, IR-3), TSS, income tax or another. */
public enum MovementTaxType {
    ITBIS, IR17, IR3, TSS, ISR, OTHER
}
