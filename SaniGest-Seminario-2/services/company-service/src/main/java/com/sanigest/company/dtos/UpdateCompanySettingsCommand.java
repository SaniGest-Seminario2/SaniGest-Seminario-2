package com.sanigest.company.dtos;

import java.util.Objects;

/** Reemplazo completo de la configuración si la versión vigente es {@code expectedVersion} (concurrencia optimista). */
public record UpdateCompanySettingsCommand(long expectedVersion, CompanySettingsValues values) {
    public UpdateCompanySettingsCommand {
        Objects.requireNonNull(values, "values");
    }
}
