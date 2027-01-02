package com.sanigest.purchasing.enums.type;

/** Payment term agreed with the supplier. Credit and Both require credit days. */
public enum SupplierPaymentTerm {
    CASH, CREDIT, BOTH;

    public boolean requiresCreditTerm() {
        return this != CASH;
    }
}
