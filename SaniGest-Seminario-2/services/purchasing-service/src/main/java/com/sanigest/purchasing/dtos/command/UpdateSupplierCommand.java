package com.sanigest.purchasing.dtos.command;

import java.util.Objects;
import java.util.UUID;

/**
 * Edit of a supplier: it replaces all the editable fields. {@code values} are the same fields as in the creation
 * (including the company), with their same validations and rules; {@code expectedVersion} is the version the client
 * read.
 */
public record UpdateSupplierCommand(UUID supplierId, long expectedVersion, CreateSupplierCommand values) {

    public UpdateSupplierCommand {
        Objects.requireNonNull(supplierId, "supplierId");
        Objects.requireNonNull(values, "values");
    }

    public long companyId() {
        return values.companyId();
    }

    /** Without contact data. */
    @Override
    public String toString() {
        return "UpdateSupplierCommand[companyId=" + companyId() + ", supplierId=" + supplierId + ", expectedVersion="
            + expectedVersion + "]";
    }
}
