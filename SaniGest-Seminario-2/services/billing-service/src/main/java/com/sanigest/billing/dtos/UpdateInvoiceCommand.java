package com.sanigest.billing.dtos;

import java.util.Objects;
import java.util.UUID;

/** Edición de un borrador con concurrencia optimista: {@code expectedVersion} es la que leyó el cliente. */
public record UpdateInvoiceCommand(UUID invoiceId, long expectedVersion, InvoiceCommand values) {

    public UpdateInvoiceCommand {
        Objects.requireNonNull(invoiceId, "invoiceId");
        Objects.requireNonNull(values, "values");
    }

    public long companyId() {
        return values.companyId();
    }
}
