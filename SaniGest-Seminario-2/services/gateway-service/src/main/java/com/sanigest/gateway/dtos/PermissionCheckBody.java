package com.sanigest.gateway.dtos;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.gateway.openapi.Values;

import java.util.Map;

import org.jspecify.annotations.Nullable;

/**
 * Result of checking several permissions. {@code allowed} is true only if all of them are granted; {@code role} is
 * null without an active membership (the reason is not given).
 */
public record PermissionCheckBody(
    boolean allowed,
    @Values(of = CompanyRole.class) @Nullable String role,
    Map<String, Boolean> decisions
) {}
