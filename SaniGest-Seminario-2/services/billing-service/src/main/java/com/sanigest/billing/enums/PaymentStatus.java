package com.sanigest.billing.enums;

/** Estado de cobro de una factura emitida. Lo moverá Cuentas por cobrar; un borrador no tiene. */
public enum PaymentStatus {
    PAID, PENDING, PARTIAL
}
