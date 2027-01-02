package com.sanigest.gateway.dtos.company;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Result of checking several permissions. {@code allowed} is true only if all of them are granted; {@code role} is
 * null without an active membership (the reason is not given).
 */
public record PermissionCheckBody(
    boolean allowed,
    @AllowedValues(of = CompanyRole.class) @Nullable String role,
    Map<String, Boolean> decisions
) {}
