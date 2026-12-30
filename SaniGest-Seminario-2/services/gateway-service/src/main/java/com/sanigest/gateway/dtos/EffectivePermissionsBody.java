package com.sanigest.gateway.dtos;

import java.util.List;

/** Effective permissions of the active membership. Guidance for the UI: the backend is still the authority. {@code readOnly}: expired subscription. */
public record EffectivePermissionsBody(long companyId, String membershipId, String role, List<String> permissions,
                                       boolean readOnly) {}
