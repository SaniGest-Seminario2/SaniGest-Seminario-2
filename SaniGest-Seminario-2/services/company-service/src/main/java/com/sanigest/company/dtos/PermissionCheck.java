package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;

import java.util.Map;

/**
 * Resultado de una comprobación de autorización distribuida. {@code role} es nulo si no hay membresía ACTIVE (y
 * entonces todas las decisiones son {@code false}). {@code invoicesPerMonth}: facturas que incluye el plan; 0 = sin límite. El orden de {@code decisions} sigue al de la solicitud.
 */
public record PermissionCheck(CompanyRole role, Map<CompanyPermission, Boolean> decisions, int invoicesPerMonth) {

    public PermissionCheck {
        decisions = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(decisions));
    }

    public boolean allowed() {
        return !decisions.isEmpty() && decisions.values().stream().allMatch(Boolean::booleanValue);
    }
}
