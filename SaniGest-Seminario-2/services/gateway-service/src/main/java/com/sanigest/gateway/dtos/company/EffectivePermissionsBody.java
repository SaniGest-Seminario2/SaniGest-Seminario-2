package com.sanigest.gateway.dtos.company;

import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

/** Effective permissions of the active membership. Guidance for the UI: the backend is still the authority. {@code readOnly}: expired subscription. */
public record EffectivePermissionsBody(
    long companyId,
    String membershipId,
    @AllowedValues(of = CompanyRole.class) String role,
    List<String> permissions,
    boolean readOnly
) {}
