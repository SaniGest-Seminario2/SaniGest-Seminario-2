package com.sanigest.billing.enums;

/**
 * De dónde sale un movimiento: cobro de factura (REC-), pago a proveedor (PAG-), registro manual (MOV-), venta de
 * contado (FAC-) o compra de contado (CMP-).
 */
public enum MovementOrigin {
    COLLECTION, SUPPLIER_PAYMENT, MANUAL, CASH_SALE, CASH_PURCHASE
}
