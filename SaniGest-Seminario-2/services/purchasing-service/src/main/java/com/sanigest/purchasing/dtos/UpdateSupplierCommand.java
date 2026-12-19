package com.sanigest.purchasing.dtos;

import java.util.Objects;
import java.util.UUID;

/**
 * Edición de un proveedor: reemplaza todos los campos editables. {@code values} son los mismos campos del alta (incluida
 * la empresa), con sus mismas validaciones y reglas; {@code expectedVersion} es la versión que leyó el cliente.
 */
public record UpdateSupplierCommand(UUID supplierId, long expectedVersion, CreateSupplierCommand values) {

    public UpdateSupplierCommand {
        Objects.requireNonNull(supplierId, "supplierId");
        Objects.requireNonNull(values, "values");
    }

    public long companyId() {
        return values.companyId();
    }

    /** Sin datos de contacto. */
    @Override
    public String toString() {
        return "UpdateSupplierCommand[companyId=" + companyId() + ", supplierId=" + supplierId + ", expectedVersion="
            + expectedVersion + "]";
    }
}
