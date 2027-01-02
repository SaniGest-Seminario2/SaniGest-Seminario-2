package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;

import java.time.LocalDate;
import java.util.Map;

/**
 * Result of a distributed authorization check. {@code role} is null if there is no ACTIVE membership (and then every decision is {@code false}).
 * {@code invoicesPerMonth}: invoices the plan includes; 0 = no limit.
 * {@code closedThrough}: last day of the closed months; null if there are none or without a membership. {@code allowNegativeStock}: that of
 * the settings; false without a membership. The order of {@code decisions} follows the request's.
 */
public record PermissionCheck(CompanyRole role, Map<CompanyPermission, Boolean> decisions, int invoicesPerMonth,
        LocalDate closedThrough, boolean allowNegativeStock) {

    public PermissionCheck {
        decisions = java.util.Collections.unmodifiableMap(new java.util.LinkedHashMap<>(decisions));
    }

    public boolean allowed() {
        return !decisions.isEmpty() && decisions.values().stream().allMatch(Boolean::booleanValue);
    }
}
