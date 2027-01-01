package com.sanigest.billing.enums.category;

/**
 * Where a movement comes from: invoice collection (REC-), supplier payment (PAG-), manual record (MOV-), cash
 * sale (FAC-), cash purchase (CMP-) or a credit note's refund (NC-).
 */
public enum MovementOrigin {
    COLLECTION, SUPPLIER_PAYMENT, MANUAL, CASH_SALE, CASH_PURCHASE, CREDIT_NOTE_REFUND, SUPPLIER_NOTE
}
