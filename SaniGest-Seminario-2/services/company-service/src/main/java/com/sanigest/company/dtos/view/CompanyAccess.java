package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.policy.CompanyModulePermissions;
import com.sanigest.company.policy.CompanyRolePermissions;
import com.sanigest.company.policy.CountryPermissions;

import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * A user's verified access to a company: it comes from a membership that was ACTIVE at the time of the query.
 * Immutable and without JPA entities, so it can be used outside the transaction that obtained it.
 * {@code readOnly}: the subscription expired or SaniGest suspended the company, and only the read permissions are
 * left. {@code plan}: the plan whose limits apply; {@code null} if none applies. {@code country}: the
 * company's, which decides the tax authority's modules. {@code disabledModules}: the ones the company does not have on,
 * whose permissions nobody has.
 */
public record CompanyAccess(UUID membershipId, Long companyId, UUID userId, CompanyRole role, boolean readOnly,
                            SubscriptionPlan plan, String country, Set<CompanyModule> disabledModules) {

    public CompanyAccess {
        Objects.requireNonNull(membershipId, "membershipId");
        Objects.requireNonNull(companyId, "companyId");
        Objects.requireNonNull(userId, "userId");
        Objects.requireNonNull(role, "role");
        disabledModules = Set.copyOf(disabledModules);
    }

    public CompanyAccess(UUID membershipId, Long companyId, UUID userId, CompanyRole role) {
        this(membershipId, companyId, userId, role, false, null, null, Set.of());
    }

    public boolean can(CompanyPermission permission) {
        return CompanyRolePermissions.hasPermission(role, permission)
            && (!readOnly || CompanyRolePermissions.allowedWhenReadOnly(permission))
            && (plan == null || plan.includes(permission))
            && CountryPermissions.includes(country, permission)
            && CompanyModulePermissions.includes(disabledModules, permission);
    }
}
