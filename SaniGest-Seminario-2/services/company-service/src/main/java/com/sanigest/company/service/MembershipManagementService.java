package com.sanigest.company.service;

import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.dtos.MemberQuery;
import com.sanigest.company.dtos.MembershipView;
import com.sanigest.company.dtos.OwnershipTransfer;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Gestión de miembros de una empresa. Cada escritura es una transacción local que:
 * <ol>
 *   <li>bloquea con {@code FOR UPDATE}, en orden de id, la membresía del actor y la del objetivo (sin interbloqueos
 *       y sin que la autorización del actor cambie antes del commit);</li>
 *   <li>autoriza al actor con su fila bloqueada (ACTIVE + permiso RBAC) <b>antes</b> de mirar al objetivo, de modo
 *       que un actor sin acceso no averigua si el objetivo existe;</li>
 *   <li>aplica {@link MembershipManagementPolicy} (no sobre sí mismo, OWNER intocable, jerarquía de delegación);</li>
 *   <li>cambia el estado con las transiciones de {@link CompanyMembership} y audita en la misma transacción.</li>
 * </ol>
 * Las operaciones repetidas son idempotentes (suspender a un suspendido, etc.): devuelven el estado actual sin
 * escribir ni auditar. Suspender o dar de baja solo afecta a esta empresa.
 */
@Service
public class MembershipManagementService {

    /** Tope de miembros sobre los que se busca por texto (cuatro lotes a User Service). Holgado para una pyme. */
    public static final int MAX_SEARCH_CANDIDATES = 2_000;

    static final String MEMBER_NOT_FOUND = "Miembro no encontrado";
    static final String ALREADY_OWNER = "El usuario indicado ya es el propietario de la empresa";
    static final String NEW_OWNER_NOT_ACTIVE = "El nuevo propietario debe ser un miembro activo de la empresa";

    private static final Logger log = LoggerFactory.getLogger(MembershipManagementService.class);

    private final CompanyRepository companies;
    private final CompanyMembershipRepository memberships;
    private final CompanyAuthorizationService authorization;
    private final SubscriptionAccess subscriptions;
    private final MembershipManagementPolicy policy;
    private final AuditTrail audit;

    public MembershipManagementService(CompanyRepository companies, CompanyMembershipRepository memberships,
            CompanyAuthorizationService authorization, SubscriptionAccess subscriptions,
            MembershipManagementPolicy policy, AuditTrail audit) {
        this.companies = companies;
        this.memberships = memberships;
        this.authorization = authorization;
        this.subscriptions = subscriptions;
        this.policy = policy;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public PageResult<MembershipView> list(Long companyId, UUID actorId, MemberQuery query) {
        Objects.requireNonNull(query, "query");
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        return PageResult.of(memberships.searchByCompany(companyId, statuses(query), roles(query), pageable(query)),
            m -> MembershipView.of(m, companyId));
    }

    /**
     * Página de miembros restringida a {@code userIds} (los que coincidieron con la búsqueda en User Service).
     * Vuelve a autorizar: entre la búsqueda y esta consulta el actor pudo perder el permiso.
     */
    @Transactional(readOnly = true)
    public PageResult<MembershipView> list(Long companyId, UUID actorId, MemberQuery query, Collection<UUID> userIds) {
        Objects.requireNonNull(query, "query");
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        if (userIds.isEmpty()) {
            return new PageResult<>(List.of(), query.page().page(), query.page().size(), 0, 0);
        }
        return PageResult.of(memberships.searchByCompanyAndUserIds(companyId, statuses(query), roles(query), userIds,
            pageable(query)), m -> MembershipView.of(m, companyId));
    }

    /**
     * IDs de usuario que cumplen los filtros de estado y rol: los candidatos que se envían a User Service para buscar
     * por nombre o correo. Autoriza antes de leer, para no enviar IDs de una empresa ajena.
     *
     * @throws ServiceException INVALID_ARGUMENT si hay más de {@link #MAX_SEARCH_CANDIDATES} candidatos
     */
    @Transactional(readOnly = true)
    public List<UUID> searchCandidates(Long companyId, UUID actorId, MemberQuery query) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        List<UUID> ids = memberships.findUserIdsByCompany(companyId, statuses(query), roles(query),
            PageRequest.of(0, MAX_SEARCH_CANDIDATES + 1));
        if (ids.size() > MAX_SEARCH_CANDIDATES) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "q: Hay demasiados miembros para buscar por texto; filtre por estado o rol");
        }
        return ids;
    }

    private static Set<MembershipStatus> statuses(MemberQuery query) {
        return query.status() == null
            ? EnumSet.of(MembershipStatus.ACTIVE, MembershipStatus.SUSPENDED) : EnumSet.of(query.status());
    }

    private static Set<CompanyRole> roles(MemberQuery query) {
        return query.role() == null ? EnumSet.allOf(CompanyRole.class) : EnumSet.of(query.role());
    }

    private static PageRequest pageable(MemberQuery query) {
        return PageRequest.of(query.page().page(), query.page().size(),
            Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));
    }

    @Transactional(readOnly = true)
    public MembershipView get(Long companyId, UUID actorId, UUID targetUserId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        return memberships.findByCompanyIdAndUserId(companyId, Objects.requireNonNull(targetUserId, "targetUserId"))
            .map(m -> MembershipView.of(m, companyId))
            .orElseThrow(MembershipManagementService::notFound);
    }

    @Transactional
    public MembershipView updateRole(Long companyId, UUID actorId, UUID targetUserId, CompanyRole newRole) {
        var locked = lock(companyId, actorId, targetUserId, CompanyPermission.MEMBERS_UPDATE_ROLE);
        CompanyMembership target = locked.requireTarget(true);
        CompanyRole previous = target.getRole();
        policy.requireRoleChange(locked.actor(), targetUserId, previous, newRole);
        if (previous == newRole) {
            return MembershipView.of(target, companyId);
        }
        if (target.getStatus() == MembershipStatus.ACTIVE) {
            subscriptions.requireSeatToChangeRole(companyId, previous, newRole);
        }
        target.changeRole(newRole);
        memberships.saveAndFlush(target);
        audit.record(AuditAction.MEMBER_ROLE_CHANGED, actorId, companyId, targetUserId, "MEMBERSHIP", target.getId(),
            "fromRole=" + previous + ",toRole=" + newRole);
        log.info("Rol de miembro cambiado: companyId={}, membershipId={}, fromRole={}, toRole={}", companyId,
            target.getId(), previous, newRole);
        return MembershipView.of(target, companyId);
    }

    @Transactional
    public MembershipView suspend(Long companyId, UUID actorId, UUID targetUserId) {
        var locked = lock(companyId, actorId, targetUserId, CompanyPermission.MEMBERS_UPDATE_STATUS);
        CompanyMembership target = locked.requireTarget(true);
        policy.requireManageableMember(locked.actor(), targetUserId, target.getRole());
        if (target.getStatus() == MembershipStatus.SUSPENDED) {
            return MembershipView.of(target, companyId);
        }
        target.suspend();
        return saveAndAudit(target, companyId, actorId, AuditAction.MEMBER_SUSPENDED);
    }

    @Transactional
    public MembershipView reactivate(Long companyId, UUID actorId, UUID targetUserId) {
        var locked = lock(companyId, actorId, targetUserId, CompanyPermission.MEMBERS_UPDATE_STATUS);
        CompanyMembership target = locked.requireTarget(true);
        policy.requireManageableMember(locked.actor(), targetUserId, target.getRole());
        if (target.getStatus() == MembershipStatus.ACTIVE) {
            return MembershipView.of(target, companyId);
        }
        subscriptions.requireSeatToActivate(companyId, target.getRole());
        target.reactivate();
        return saveAndAudit(target, companyId, actorId, AuditAction.MEMBER_REACTIVATED);
    }

    /** Baja lógica (INACTIVE). Idempotente: una baja repetida devuelve el estado actual. */
    @Transactional
    public MembershipView remove(Long companyId, UUID actorId, UUID targetUserId) {
        var locked = lock(companyId, actorId, targetUserId, CompanyPermission.MEMBERS_REMOVE);
        CompanyMembership target = locked.requireTarget(false);
        policy.requireManageableMember(locked.actor(), targetUserId, target.getRole());
        if (target.getStatus() == MembershipStatus.INACTIVE) {
            return MembershipView.of(target, companyId);
        }
        target.remove();
        return saveAndAudit(target, companyId, actorId, AuditAction.MEMBER_REMOVED);
    }

    /**
     * Transfiere la propiedad (modelo de un único OWNER). Solo el OWNER activo; el destino debe ser un miembro ACTIVE.
     * En una transacción: bloquea la empresa (serializa transferencias), degrada al OWNER actual a ADMIN y
     * <b>después</b> promueve al destino (el índice único parcial de OWNER se comprueba por sentencia), y actualiza la
     * proyección {@code companies.owner_id}.
     */
    @Transactional
    public OwnershipTransfer transferOwnership(Long companyId, UUID actorId, UUID newOwnerId) {
        Objects.requireNonNull(newOwnerId, "newOwnerId");
        var locked = lock(companyId, actorId, newOwnerId, CompanyPermission.COMPANY_OWNERSHIP_TRANSFER);
        CompanyMembership current = locked.actorMembership();
        if (current.getRole() != CompanyRole.OWNER) {
            // Defensa en profundidad: el permiso ya es exclusivo del OWNER.
            throw CompanyAuthorizationService.denied();
        }
        if (actorId.equals(newOwnerId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ALREADY_OWNER);
        }
        CompanyMembership target = locked.target();
        if (target == null) {
            throw notFound();
        }
        if (target.getStatus() != MembershipStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NEW_OWNER_NOT_ACTIVE);
        }
        Company company = companies.findByIdForUpdate(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Empresa no encontrada"));

        CompanyRole targetPreviousRole = target.getRole();
        current.demoteFromOwner();
        memberships.saveAndFlush(current);
        target.promoteToOwner();
        memberships.saveAndFlush(target);
        company.changeOwner(newOwnerId);
        companies.saveAndFlush(company);

        audit.record(AuditAction.OWNERSHIP_TRANSFERRED, actorId, companyId, newOwnerId, "COMPANY", companyId,
            "previousOwnerMembership=" + current.getId() + ",newOwnerPreviousRole=" + targetPreviousRole);
        log.info("Propiedad transferida: companyId={}, previousOwnerMembership={}, newOwnerMembership={}", companyId,
            current.getId(), target.getId());
        return new OwnershipTransfer(companyId, MembershipView.of(current, companyId), MembershipView.of(target, companyId));
    }

    private MembershipView saveAndAudit(CompanyMembership target, Long companyId, UUID actorId, AuditAction action) {
        memberships.saveAndFlush(target);
        audit.record(action, actorId, companyId, target.getUserId(), "MEMBERSHIP", target.getId(),
            "role=" + target.getRole());
        log.info("Membresía actualizada: companyId={}, membershipId={}, action={}, status={}", companyId,
            target.getId(), action, target.getStatus());
        return MembershipView.of(target, companyId);
    }

    /**
     * Bloquea actor y objetivo en una sola consulta ordenada y autoriza al actor con su fila bloqueada. Un actor sin
     * membresía ACTIVE o sin el permiso recibe la denegación genérica, exista o no el objetivo.
     */
    private Locked lock(Long companyId, UUID actorId, UUID targetUserId, CompanyPermission permission) {
        if (actorId == null) {
            throw CommonErrors.authenticationRequired();
        }
        if (companyId == null || companyId <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        Objects.requireNonNull(targetUserId, "targetUserId");
        var rows = memberships.lockByCompanyIdAndUserIds(companyId,
            Set.copyOf(java.util.List.of(actorId, targetUserId)));
        CompanyMembership actorRow = rows.stream().filter(m -> m.getUserId().equals(actorId)).findFirst()
            .filter(m -> m.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(CompanyAuthorizationService::denied);
        CompanyAccess access = authorization.requirePermission(actorRow, companyId, actorId, permission);
        CompanyMembership targetRow = rows.stream().filter(m -> m.getUserId().equals(targetUserId)).findFirst()
            .orElse(null);
        return new Locked(access, actorRow, targetRow);
    }

    private record Locked(CompanyAccess actor, CompanyMembership actorMembership, CompanyMembership target) {

        /** @param excludeInactive {@code true} si una baja (INACTIVE) cuenta como inexistente para la operación */
        CompanyMembership requireTarget(boolean excludeInactive) {
            if (target == null || (excludeInactive && target.getStatus() == MembershipStatus.INACTIVE)) {
                throw notFound();
            }
            return target;
        }
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, MEMBER_NOT_FOUND);
    }
}
