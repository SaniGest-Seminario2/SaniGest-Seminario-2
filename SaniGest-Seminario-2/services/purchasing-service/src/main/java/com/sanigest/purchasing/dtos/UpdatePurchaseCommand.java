package com.sanigest.purchasing.dtos;

import java.util.Objects;
import java.util.UUID;

/** Edición de un borrador con concurrencia optimista: {@code expectedVersion} es la que leyó el cliente. */
public record UpdatePurchaseCommand(UUID purchaseId, long expectedVersion, PurchaseCommand values) {

    public UpdatePurchaseCommand {
        Objects.requireNonNull(purchaseId, "purchaseId");
        Objects.requireNonNull(values, "values");
    }

    public long companyId() {
        return values.companyId();
    }
}
