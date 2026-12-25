package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;

import java.util.List;
import java.util.UUID;

/** Permisos efectivos de una membresía ACTIVE, ordenados por nombre. Informativos: el backend vuelve a autorizar. */
public record EffectivePermissions(Long companyId, UUID membershipId, CompanyRole role,
                                   List<CompanyPermission> permissions, boolean readOnly) {
    public EffectivePermissions {
        permissions = List.copyOf(permissions);
    }
}
