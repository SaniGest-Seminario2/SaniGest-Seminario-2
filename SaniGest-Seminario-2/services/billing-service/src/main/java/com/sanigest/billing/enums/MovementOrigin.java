package com.sanigest.billing.enums;

/** De dónde sale un movimiento: cobro de factura (REC-), pago a proveedor (PAG-) o registro manual (MOV-). */
public enum MovementOrigin {
    COLLECTION, SUPPLIER_PAYMENT, MANUAL
}
