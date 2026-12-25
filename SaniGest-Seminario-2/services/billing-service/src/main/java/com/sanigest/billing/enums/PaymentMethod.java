package com.sanigest.billing.enums;

/** Forma de pago de un cobro. Transferencia y cheque exigen referencia. */
public enum PaymentMethod {
    CASH, TRANSFER, CARD, CHECK;

    public boolean requiresReference() {
        return this == TRANSFER || this == CHECK;
    }
}
