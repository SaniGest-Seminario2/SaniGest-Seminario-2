package com.sanigest.gateway.dtos;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.gateway.openapi.Values;

import java.util.List;

/** Effective permissions of the active membership. Guidance for the UI: the backend is still the authority. {@code readOnly}: expired subscription. */
public record EffectivePermissionsBody(
    long companyId,
    String membershipId,
    @Values(of = CompanyRole.class) String role,
    List<String> permissions,
    boolean readOnly
) {}
