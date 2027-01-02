package com.sanigest.purchasing.dtos.command;

import java.util.Objects;
import java.util.UUID;

/** Idempotent creation: the same {@code idempotencyKey} in the company returns the record created the first time. */
public record CreatePurchaseCommand(PurchaseCommand values, UUID idempotencyKey) {

    public CreatePurchaseCommand {
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    public long companyId() {
        return values.companyId();
    }
}
