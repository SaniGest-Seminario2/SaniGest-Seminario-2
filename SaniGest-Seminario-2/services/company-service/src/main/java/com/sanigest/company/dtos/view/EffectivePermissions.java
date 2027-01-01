package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyModule;

import java.util.List;
import java.util.UUID;

/**
 * Effective permissions of an ACTIVE membership, sorted by name. Informative: the backend authorizes again.
 * {@code disabledModules}: for the screens of the modules with no permission of their own.
 */
public record EffectivePermissions(Long companyId, UUID membershipId, CompanyRole role,
                                   List<CompanyPermission> permissions, boolean readOnly,
                                   List<CompanyModule> disabledModules) {
    public EffectivePermissions {
        permissions = List.copyOf(permissions);
        disabledModules = List.copyOf(disabledModules);
    }
}
