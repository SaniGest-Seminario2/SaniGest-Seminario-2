package com.sanigest.purchasing.enums;

/** Condición de pago pactada con el proveedor. Crédito y Ambas exigen un plazo de crédito. */
public enum SupplierPaymentTerm {
    CASH, CREDIT, BOTH;

    public boolean requiresCreditTerm() {
        return this != CASH;
    }
}
