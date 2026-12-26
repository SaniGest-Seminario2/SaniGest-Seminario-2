package com.sanigest.billing.enums;

/**
 * Un borrador se edita; una factura emitida es inmutable (las correcciones serán notas de crédito o anulaciones).
 * {@code OPENING_BALANCE} no es una factura de SaniGest: es lo que un cliente ya debía. Solo es cuenta por cobrar; las
 * ventas, los reportes fiscales y todo lo que lee facturas filtran por {@code ISSUED} y no lo ven.
 */
public enum InvoiceStatus {
    DRAFT, ISSUED, OPENING_BALANCE
}
