package com.sanigest.company.dtos;

import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.SubscriptionPlan;

import java.util.Objects;
import java.util.UUID;
import com.sanigest.company.policy.CompanyRolePermissions;

/**
 * Acceso verificado de un usuario a una empresa: proviene de una membresía ACTIVE en el momento de la consulta.
 * Inmutable y sin entidades JPA, para poder usarse fuera de la transacción que lo obtuvo.
 * {@code readOnly}: la suscripción venció o SaniGest suspendió la empresa, y solo quedan los permisos de consulta.
 * {@code plan}: el plan cuyos límites se aplican; {@code null} si no se aplica ninguno.
 */
public record CompanyAccess(UUID membershipId, Long companyId, UUID userId, CompanyRole role, boolean readOnly,
                            SubscriptionPlan plan) {

    public CompanyAccess {
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
    }

    public CompanyAccess(UUID membershipId, Long companyId, UUID userId, CompanyRole role) {
        this(membershipId, companyId, userId, role, false, null);
    }

    public boolean can(CompanyPermission permission) {
        return CompanyRolePermissions.hasPermission(role, permission)
            && (!readOnly || CompanyRolePermissions.allowedWhenReadOnly(permission))
            && (plan == null || plan.includes(permission));
    }
}
