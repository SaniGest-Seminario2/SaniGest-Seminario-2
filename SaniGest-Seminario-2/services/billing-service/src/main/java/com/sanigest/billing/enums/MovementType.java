package com.sanigest.billing.enums;

/** Una transferencia interna mueve dinero entre cuentas propias: se lista, pero no es ingreso ni egreso. */
public enum MovementType {
    INCOME, EXPENSE, INTERNAL_TRANSFER
}
