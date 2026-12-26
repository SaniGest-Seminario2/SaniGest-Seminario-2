package com.sanigest.billing.enums;

/**
 * De dónde sale un movimiento: cobro de factura (REC-), pago a proveedor (PAG-), registro manual (MOV-), venta de
 * contado (FAC-), compra de contado (CMP-) o devolución de una nota de crédito (NC-).
 */
public enum MovementOrigin {
    COLLECTION, SUPPLIER_PAYMENT, MANUAL, CASH_SALE, CASH_PURCHASE, CREDIT_NOTE_REFUND, SUPPLIER_NOTE
}
