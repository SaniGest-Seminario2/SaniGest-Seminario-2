package com.sanigest.billing.enums.type;

/** Payment method of a collection. Transfer and check require a reference. */
public enum PaymentMethod {
    CASH, TRANSFER, CARD, CHECK;

    public boolean requiresReference() {
        return this == TRANSFER || this == CHECK;
    }
}
