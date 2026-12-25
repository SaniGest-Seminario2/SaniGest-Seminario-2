package com.sanigest.billing.enums;

/** Estado de cobro de una factura emitida. Lo mueven los cobros (Cuentas por cobrar); un borrador no tiene. */
public enum PaymentStatus {
    PAID, PENDING, PARTIAL
}
