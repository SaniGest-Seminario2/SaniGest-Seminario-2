package com.sanigest.purchasing.enums;

/** Forma de pago a un proveedor. Transferencia y cheque exigen referencia. */
public enum SupplierPaymentMethod {
    CASH, TRANSFER, CARD, CHECK;

    public boolean requiresReference() {
        return this == TRANSFER || this == CHECK;
    }
}
