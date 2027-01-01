package com.sanigest.company.dtos.view;

import java.time.Instant;
import java.util.UUID;

/**
 * Current settings. {@code version = 0} means they were never saved (default values) and then
 * {@code updatedAt} and {@code updatedBy} are null.
 */
public record CompanySettingsView(Long companyId, long version, CompanySettingsValues values, Instant updatedAt,
        UUID updatedBy) {}
