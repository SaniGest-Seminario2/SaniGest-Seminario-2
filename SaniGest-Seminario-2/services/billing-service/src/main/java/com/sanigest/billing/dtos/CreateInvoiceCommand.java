package com.sanigest.billing.dtos;

import java.util.Objects;
import java.util.UUID;

/** Alta idempotente: la misma {@code idempotencyKey} en la empresa devuelve la factura creada la primera vez. */
public record CreateInvoiceCommand(InvoiceCommand values, UUID idempotencyKey) {

    public CreateInvoiceCommand {
        Objects.requireNonNull(values, "values");
        Objects.requireNonNull(idempotencyKey, "idempotencyKey");
    }

    public long companyId() {
        return values.companyId();
    }
}
