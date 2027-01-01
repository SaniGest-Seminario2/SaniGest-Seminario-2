package com.sanigest.purchasing.dtos.command;

import java.util.Objects;
import java.util.UUID;

/** Edit of a draft with optimistic concurrency: {@code expectedVersion} is the one the client read. */
public record UpdatePurchaseCommand(UUID purchaseId, long expectedVersion, PurchaseCommand values) {

    public UpdatePurchaseCommand {
        Objects.requireNonNull(purchaseId, "purchaseId");
        Objects.requireNonNull(values, "values");
    }

    public long companyId() {
        return values.companyId();
    }
}
