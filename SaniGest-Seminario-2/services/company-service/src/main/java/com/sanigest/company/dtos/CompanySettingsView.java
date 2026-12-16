package com.sanigest.company.dtos;

import java.time.Instant;
import java.util.UUID;

/**
 * Configuración vigente. {@code version = 0} indica que nunca se guardó (valores por defecto) y entonces
 * {@code updatedAt} y {@code updatedBy} son nulos.
 */
public record CompanySettingsView(Long companyId, long version, CompanySettingsValues values, Instant updatedAt,
        UUID updatedBy) {}
