package com.sanigest.billing.enums;

/** Filtro de estado de cuentas por cobrar: el de pago, u {@code OVERDUE} (saldo > 0 y vencimiento anterior a hoy). */
public enum ReceivableStatusFilter {
    PENDING, PARTIAL, PAID, OVERDUE
}
