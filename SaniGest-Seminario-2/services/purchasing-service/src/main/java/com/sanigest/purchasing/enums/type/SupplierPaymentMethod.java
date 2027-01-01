package com.sanigest.purchasing.enums.type;

/** Payment method to a supplier. Transfer and check require a reference. */
public enum SupplierPaymentMethod {
    CASH, TRANSFER, CARD, CHECK;

    public boolean requiresReference() {
        return this == TRANSFER || this == CHECK;
    }
}
