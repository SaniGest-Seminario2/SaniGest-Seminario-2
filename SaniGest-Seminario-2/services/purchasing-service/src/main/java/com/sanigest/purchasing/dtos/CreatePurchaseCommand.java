package com.sanigest.purchasing.dtos;

import java.util.Objects;
import java.util.UUID;

/** Alta idempotente: la misma {@code idempotencyKey} en la empresa devuelve el registro creado la primera vez. */
public record CreatePurchaseCommand(PurchaseCommand values, UUID idempotencyKey) {

    public CreatePurchaseCommand {
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    public long companyId() {
        return values.companyId();
    }
}
