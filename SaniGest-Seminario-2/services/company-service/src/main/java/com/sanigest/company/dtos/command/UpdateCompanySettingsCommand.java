package com.sanigest.company.dtos.command;

import com.sanigest.company.dtos.view.CompanySettingsValues;

import java.util.Objects;

/** Full replacement of the settings if the current version is {@code expectedVersion} (optimistic concurrency). */
public record UpdateCompanySettingsCommand(long expectedVersion, CompanySettingsValues values) {
    public UpdateCompanySettingsCommand {
        Objects.requireNonNull(values, "values");
    }
}
