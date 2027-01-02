package com.sanigest.company.service;

import com.sanigest.company.dtos.query.MemberQuery;
import com.sanigest.company.dtos.view.CompanyAccess;
import com.sanigest.company.dtos.view.MembershipView;
import com.sanigest.company.dtos.view.OwnershipTransfer;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.exceptions.CompanyAuthorizationErrors;
import com.sanigest.company.exceptions.MembershipErrors;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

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
 * Management of a company's members. Each write is a local transaction that:
 * <ol>
 *   <li>locks with {@code FOR UPDATE}, in id order, the actor's membership and the target's (no deadlocks
 *       and without the actor's authorization changing before the commit);</li>
 *   <li>authorizes the actor with their row locked (ACTIVE + RBAC permission) <b>before</b> looking at the target, so
 *       that an actor without access does not find out whether the target exists;</li>
 *   <li>applies {@link MembershipManagementPolicy} (not on oneself, untouchable OWNER, delegation hierarchy);</li>
 *   <li>changes the status with {@link CompanyMembership}'s transitions and audits in the same transaction.</li>
 * </ol>
 * Repeated operations are idempotent (suspending someone suspended, etc.): they return the current status without
 * writing or auditing. Suspending or removing only affects this company.
 */
@Service
public class MembershipManagementService {

    /** Cap on the members searched by text (four batches to User Service). Ample for a small business. */
    public static final int MAX_SEARCH_CANDIDATES = 2_000;

    private static final Logger log = LoggerFactory.getLogger(MembershipManagementService.class);

    private final CompanyRepository companies;
    private final CompanyMembershipRepository memberships;
    private final CompanyAuthorizationService authorization;
    private final SubscriptionAccessService subscriptions;
    private final MembershipManagementPolicy policy;
    private final AuditService audit;

    public MembershipManagementService(CompanyRepository companies, CompanyMembershipRepository memberships,
            CompanyAuthorizationService authorization, SubscriptionAccessService subscriptions,
            MembershipManagementPolicy policy, AuditService audit) {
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
        return PageResult.of(memberships.searchByCompany(companyId, statusesToSearch(query), rolesToSearch(query),
            toPageRequest(query)),
            membership -> MembershipView.of(membership, companyId));
    }

    /**
     * Page of members restricted to {@code userIds} (the ones that matched the search in User Service).
     * It authorizes again: between the search and this query the actor may have lost the permission.
     */
    @Transactional(readOnly = true)
    public PageResult<MembershipView> list(Long companyId, UUID actorId, MemberQuery query, Collection<UUID> userIds) {
        Objects.requireNonNull(query, "query");
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        if (userIds.isEmpty()) {
            return new PageResult<>(List.of(), query.page().page(), query.page().size(), 0, 0);
        }
        return PageResult.of(memberships.searchByCompanyAndUserIds(companyId, statusesToSearch(query),
            rolesToSearch(query), userIds,
            toPageRequest(query)), membership -> MembershipView.of(membership, companyId));
    }

    /**
     * User IDs that match the status and role filters: the candidates sent to User Service to search by name or
     * email. It authorizes before reading, so as not to send IDs from someone else's company.
     *
     * @throws ServiceException INVALID_ARGUMENT if there are more than {@link #MAX_SEARCH_CANDIDATES} candidates
     */
    @Transactional(readOnly = true)
    public List<UUID> searchCandidates(Long companyId, UUID actorId, MemberQuery query) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        List<UUID> ids = memberships.findUserIdsByCompany(companyId, statusesToSearch(query), rolesToSearch(query),
            PageRequest.of(0, MAX_SEARCH_CANDIDATES + 1));
        if (ids.size() > MAX_SEARCH_CANDIDATES) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "q: tooManyMembers");
        }
        return ids;
    }

    private static Set<MembershipStatus> statusesToSearch(MemberQuery query) {
        return query.status() == null
            ? EnumSet.of(MembershipStatus.ACTIVE, MembershipStatus.SUSPENDED) : EnumSet.of(query.status());
    }

    private static Set<CompanyRole> rolesToSearch(MemberQuery query) {
        return query.role() == null ? EnumSet.allOf(CompanyRole.class) : EnumSet.of(query.role());
    }

    private static PageRequest toPageRequest(MemberQuery query) {
        return PageRequest.of(query.page().page(), query.page().size(),
            Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));
    }

    @Transactional(readOnly = true)
    public MembershipView get(Long companyId, UUID actorId, UUID targetUserId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.MEMBERS_READ);
        return memberships.findByCompanyIdAndUserId(companyId, Objects.requireNonNull(targetUserId, "targetUserId"))
            .map(membership -> MembershipView.of(membership, companyId))
            .orElseThrow(MembershipErrors::notFound);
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
        log.info("Member role changed: companyId={}, membershipId={}, fromRole={}, toRole={}", companyId,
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

    /** Soft removal (INACTIVE). Idempotent: a repeated removal returns the current status. */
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
     * Transfers ownership (single OWNER model). Only the active OWNER; the target must be an ACTIVE member.
     * In one transaction: it locks the company (it serializes transfers), demotes the current OWNER to ADMIN and
     * <b>then</b> promotes the target (OWNER's partial unique index is checked per statement), and updates the
     * {@code companies.owner_id} projection.
     */
    @Transactional
    public OwnershipTransfer transferOwnership(Long companyId, UUID actorId, UUID newOwnerId) {
        Objects.requireNonNull(newOwnerId, "newOwnerId");
        var locked = lock(companyId, actorId, newOwnerId, CompanyPermission.COMPANY_OWNERSHIP_TRANSFER);
        CompanyMembership current = locked.actorMembership();
        if (current.getRole() != CompanyRole.OWNER) {
            // Defense in depth: the permission is already exclusive to the OWNER.
            throw CompanyAuthorizationErrors.denied();
        }
        if (actorId.equals(newOwnerId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, MembershipErrors.ALREADY_OWNER);
        }
        CompanyMembership target = locked.target();
        if (target == null) {
            throw MembershipErrors.notFound();
        }
        if (target.getStatus() != MembershipStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, MembershipErrors.NEW_OWNER_NOT_ACTIVE);
        }
        Company company = companies.findByIdForUpdate(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Company not found"));

        CompanyRole targetPreviousRole = target.getRole();
        current.demoteFromOwner();
        memberships.saveAndFlush(current);
        target.promoteToOwner();
        memberships.saveAndFlush(target);
        company.changeOwner(newOwnerId);
        companies.saveAndFlush(company);

        audit.record(AuditAction.OWNERSHIP_TRANSFERRED, actorId, companyId, newOwnerId, "COMPANY", companyId,
            "previousOwnerMembership=" + current.getId() + ",newOwnerPreviousRole=" + targetPreviousRole);
        log.info("Ownership transferred: companyId={}, previousOwnerMembership={}, newOwnerMembership={}", companyId,
            current.getId(), target.getId());
        return new OwnershipTransfer(companyId, MembershipView.of(current, companyId), MembershipView.of(target, companyId));
    }

    private MembershipView saveAndAudit(CompanyMembership target, Long companyId, UUID actorId, AuditAction action) {
        memberships.saveAndFlush(target);
        audit.record(action, actorId, companyId, target.getUserId(), "MEMBERSHIP", target.getId(),
            "role=" + target.getRole());
        log.info("Membership updated: companyId={}, membershipId={}, action={}, status={}", companyId,
            target.getId(), action, target.getStatus());
        return MembershipView.of(target, companyId);
    }

    /**
     * Locks actor and target in a single ordered query and authorizes the actor with their row locked. An actor
     * without an ACTIVE membership or without the permission gets the generic denial, whether the target exists or
     * not.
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
        CompanyMembership actorRow = rows.stream().filter(membership -> membership.getUserId().equals(actorId))
            .findFirst()
            .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE)
            .orElseThrow(CompanyAuthorizationErrors::denied);
        CompanyAccess access = authorization.requirePermission(actorRow, companyId, actorId, permission);
        CompanyMembership targetRow = rows.stream().filter(membership -> membership.getUserId().equals(targetUserId))
            .findFirst()
            .orElse(null);
        return new Locked(access, actorRow, targetRow);
    }

    private record Locked(CompanyAccess actor, CompanyMembership actorMembership, CompanyMembership target) {

        /** @param excludeInactive {@code true} if a removed one (INACTIVE) counts as nonexistent for the operation */
        CompanyMembership requireTarget(boolean excludeInactive) {
            if (target == null || (excludeInactive && target.getStatus() == MembershipStatus.INACTIVE)) {
                throw MembershipErrors.notFound();
            }
            return target;
        }
    }
}
