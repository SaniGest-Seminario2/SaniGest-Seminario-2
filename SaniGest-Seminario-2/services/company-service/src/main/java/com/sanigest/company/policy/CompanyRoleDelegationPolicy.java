package com.sanigest.company.policy;

import static com.sanigest.company.enums.CompanyRole.*;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.EnumMap;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

/**
 * Which roles each company role can assign. It is independent of {@link CompanyRolePermissions}: having
 * {@code MEMBERS_INVITE} or {@code MEMBERS_UPDATE_ROLE} means that the actor can run the action, not which
 * roles they can take another user to.
 * <ul>
 *   <li>OWNER is never assigned by delegation: ownership is born with the company or with a future
 *   explicit
 *       transfer process.</li>
 *   <li>Only OWNER assigns ADMIN; ADMIN cannot create peers or superiors.</li>
 *   <li>Denied by default: a role missing from the table, or null, delegates nothing. Neither
 *       {@code ordinal()} nor the declaration order is used as a hierarchy.</li>
 * </ul>
 * It is reusable for other role assignments, but it does not replace each use case's specific rules
 * (self-elevation, last OWNER, etc.). Stateless and without database access.
 */
@Component
public class CompanyRoleDelegationPolicy {

    static final String DELEGATION_DENIED = "No tienes permisos para asignar el rol solicitado";

    private static final Set<CompanyRole> OPERATIONAL_ROLES = Set.of(BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER);

    private static final Map<CompanyRole, Set<CompanyRole>> DELEGABLE = build();

    private static Map<CompanyRole, Set<CompanyRole>> build() {
        var policy = new EnumMap<CompanyRole, Set<CompanyRole>>(CompanyRole.class);
        policy.put(OWNER, Set.of(ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER));
        policy.put(ADMIN, OPERATIONAL_ROLES);
        policy.put(BILLER, Set.of());
        policy.put(CASHIER, Set.of());
        policy.put(SELLER, Set.of());
        policy.put(PURCHASING_MANAGER, Set.of());
        policy.put(ACCOUNTANT, Set.of());
        policy.put(VIEWER, Set.of());
        return Map.copyOf(policy);
    }

    /** Roles that {@code actorRole} can assign. Immutable set; empty if the role is null or unknown. */
    public Set<CompanyRole> getDelegableRoles(CompanyRole actorRole) {
        return actorRole == null ? Set.of() : DELEGABLE.getOrDefault(actorRole, Set.of());
    }

    public boolean canDelegate(CompanyRole actorRole, CompanyRole targetRole) {
        return targetRole != null && targetRole != OWNER && getDelegableRoles(actorRole).contains(targetRole);
    }

    /**
     * @throws ServiceException INVALID_ARGUMENT if the target role is null or OWNER (nobody can assign it);
     *                          PERMISSION_DENIED if the actor cannot delegate it
     */
    public void requireDelegableRole(CompanyRole actorRole, CompanyRole targetRole) {
        if (targetRole == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "El rol es obligatorio");
        }
        if (targetRole == OWNER) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "El rol OWNER no puede asignarse por delegación");
        }
        if (!canDelegate(actorRole, targetRole)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, DELEGATION_DENIED);
        }
    }
}
