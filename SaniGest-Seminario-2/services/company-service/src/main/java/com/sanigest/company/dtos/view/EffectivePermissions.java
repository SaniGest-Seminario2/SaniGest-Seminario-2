package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;

import java.util.List;
import java.util.UUID;

/** Effective permissions of an ACTIVE membership, sorted by name. Informative: the backend authorizes again. */
public record EffectivePermissions(Long companyId, UUID membershipId, CompanyRole role,
                                   List<CompanyPermission> permissions, boolean readOnly) {
    public EffectivePermissions {
        permissions = List.copyOf(permissions);
    }
}
