package com.sanigest.purchasing.enums;

/**
 * Estado del documento: un borrador se edita; un registro es inmutable (se corregirá con notas de crédito o anulaciones).
 * {@code OPENING_BALANCE} no es una compra de SaniGest: es lo que la empresa ya debía. Solo es cuenta por pagar; las
 * compras, el 606 y todo lo que lee registros filtran por {@code REGISTERED} y no lo ven.
 */
public enum PurchaseStatus {
    DRAFT, REGISTERED, OPENING_BALANCE
}
