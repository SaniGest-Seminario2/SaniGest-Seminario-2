package com.sanigest.purchasing.enums;

/** Filtro de estado de cuentas por pagar: el de pago, u {@code OVERDUE} (saldo > 0 y vencimiento anterior a hoy). */
public enum PayableStatusFilter {
    PENDING, PARTIAL, PAID, OVERDUE
}
