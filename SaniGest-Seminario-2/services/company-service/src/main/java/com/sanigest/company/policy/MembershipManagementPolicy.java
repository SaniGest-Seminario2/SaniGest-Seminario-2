package com.sanigest.company.policy;

import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Qué miembros e invitaciones puede administrar un actor, además del permiso RBAC de la operación. Centraliza las
 * invariantes de protección del propietario descritas en {@code docs/company-rbac.md}:
 * <ol>
 *   <li><b>Sobre sí mismo</b>: nadie cambia su propio rol ni suspende o da de baja su propia membresía por estas
 *       operaciones (evita la autoelevación y que un OWNER deje la empresa sin propietario).</li>
 *   <li><b>OWNER intocable</b>: la membresía OWNER no se modifica, suspende ni da de baja; solo cambia mediante
 *       {@code TransferOwnership}. Por tanto nunca se elimina al último (y único) OWNER.</li>
 *   <li><b>Jerarquía de delegación</b>: un actor solo administra a miembros (o invitaciones) cuyo rol él mismo
 *       podría asignar ({@link CompanyRoleDelegationPolicy}). ADMIN administra roles operativos; no a otros ADMIN.</li>
 *   <li><b>Nuevo rol</b>: debe ser delegable por el actor (OWNER nunca se asigna por esta vía).</li>
 * </ol>
 * Denegación por defecto y sin acceso a base de datos. Los mensajes no revelan datos del objetivo.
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

    /** {@code true} si {@code actor} puede administrar a un miembro {@code targetUserId} con rol {@code targetRole}. */
    public boolean canManageMember(CompanyAccess actor, UUID targetUserId, CompanyRole targetRole) {
        return actor != null && targetUserId != null && targetRole != null
            && !actor.userId().equals(targetUserId)
            && targetRole != CompanyRole.OWNER
            && delegation.canDelegate(actor.role(), targetRole);
    }

    /** @throws ServiceException PERMISSION_DENIED con el motivo (propio, OWNER o jerarquía) */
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
     * Cambio de rol: el miembro debe ser administrable y el rol nuevo, delegable por el actor.
     *
     * @throws ServiceException INVALID_ARGUMENT si el rol nuevo es nulo u OWNER; PERMISSION_DENIED en otro caso
     */
    public void requireRoleChange(CompanyAccess actor, UUID targetUserId, CompanyRole currentRole, CompanyRole newRole) {
        requireManageableMember(actor, targetUserId, currentRole);
        delegation.requireDelegableRole(actor.role(), newRole);
    }

    /**
     * Revocar o reenviar: el actor debe poder asignar el rol de la invitación. Así un ADMIN no anula ni reenvía una
     * invitación de ADMIN creada por el OWNER.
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
