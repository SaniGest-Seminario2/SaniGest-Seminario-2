package com.sanigest.company.policy;

import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Which members and invitations an actor can manage, besides the operation's RBAC permission. It centralizes the owner
 * protection invariants described in {@code docs/company-rbac.md}:
 * <ol>
 *   <li><b>On oneself</b>: nobody changes their own role or suspends or removes their own membership through these
 *       operations (it avoids self-elevation and an OWNER leaving the company without an owner).</li>
 *   <li><b>Untouchable OWNER</b>: the OWNER membership is not modified, suspended or removed; it only changes through
 *       {@code TransferOwnership}. So the last (and only) OWNER is never removed.</li>
 *   <li><b>Delegation hierarchy</b>: an actor only manages members (or invitations) whose role they themselves
 *       could assign ({@link CompanyRoleDelegationPolicy}). ADMIN manages operational roles; not other ADMINs.</li>
 *   <li><b>New role</b>: the actor must be able to delegate it (OWNER is never assigned this way).</li>
 * </ol>
 * Denied by default and without database access. The messages do not reveal the target's data.
 */
@Component
public class MembershipManagementPolicy {

    static final String SELF_MANAGEMENT = "No puede modificar su propia membresía";
    static final String OWNER_PROTECTED = "La membresía del propietario solo cambia mediante una transferencia de propiedad";
    static final String NOT_MANAGEABLE = "No tienes permisos para administrar a este miembro";
    static final String INVITATION_NOT_MANAGEABLE = "No tienes permisos para administrar esta invitación";

    private final CompanyRoleDelegationPolicy delegation;

    public MembershipManagementPolicy(CompanyRoleDelegationPolicy delegation) {
        this.delegation = delegation;
    }

    /** {@code true} if {@code actor} can manage a member {@code targetUserId} with the role {@code targetRole}. */
    public boolean canManageMember(CompanyAccess actor, UUID targetUserId, CompanyRole targetRole) {
        return actor != null && targetUserId != null && targetRole != null
            && !actor.userId().equals(targetUserId)
            && targetRole != CompanyRole.OWNER
            && delegation.canDelegate(actor.role(), targetRole);
    }

    /** @throws ServiceException PERMISSION_DENIED with the reason (oneself, OWNER or hierarchy) */
    public void requireManageableMember(CompanyAccess actor, UUID targetUserId, CompanyRole targetRole) {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(targetUserId, "targetUserId");
        Objects.requireNonNull(targetRole, "targetRole");
        if (actor.userId().equals(targetUserId)) {
            throw denied(SELF_MANAGEMENT);
        }
        if (targetRole == CompanyRole.OWNER) {
            throw denied(OWNER_PROTECTED);
        }
        if (!delegation.canDelegate(actor.role(), targetRole)) {
            throw denied(NOT_MANAGEABLE);
        }
    }

    /**
     * Role change: the actor must be able to manage the member and to delegate the new role.
     *
     * @throws ServiceException INVALID_ARGUMENT if the new role is null or OWNER; PERMISSION_DENIED otherwise
     */
    public void requireRoleChange(CompanyAccess actor, UUID targetUserId, CompanyRole currentRole, CompanyRole newRole) {
        requireManageableMember(actor, targetUserId, currentRole);
        delegation.requireDelegableRole(actor.role(), newRole);
    }

    /**
     * Revoking or resending: the actor must be able to assign the invitation's role. That way an ADMIN neither
     * cancels nor resends an ADMIN invitation created by the OWNER.
     */
    public void requireManageableInvitation(CompanyAccess actor, CompanyRole invitationRole) {
        Objects.requireNonNull(actor, "actor");
        if (invitationRole == null || !delegation.canDelegate(actor.role(), invitationRole)) {
            throw denied(INVITATION_NOT_MANAGEABLE);
        }
    }

    private static ServiceException denied(String message) {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, message);
    }
}
