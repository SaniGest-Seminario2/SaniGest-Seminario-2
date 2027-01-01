package com.sanigest.billing.enums.type;

/** An internal transfer moves money between the company's own accounts: it is listed, but it is neither income nor expense. */
public enum MovementType {
    INCOME, EXPENSE, INTERNAL_TRANSFER
}
