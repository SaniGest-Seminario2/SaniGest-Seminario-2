package com.sanigest.company.service;

import com.sanigest.company.dtos.view.CompanyAccess;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.exceptions.CompanyAuthorizationErrors;
import com.sanigest.company.policy.CompanyModulePermissions;
import com.sanigest.company.policy.CompanyModulePolicy;
import com.sanigest.company.policy.CompanyRolePermissions;
import com.sanigest.company.policy.CountryPermissions;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyModuleSwitchRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Evaluates an actor's company authorization (RBAC) within a specific company.
 * <ul>
 *   <li>It denies by default: without an ACTIVE membership, a role or an explicit permission, there is no
 *   access.</li>
 *   <li>Always in the context of {@code companyId}: a role in one company never authorizes in another.</li>
 *   <li>{@code userId} is the already resolved actor's internal UUID (CurrentUserResolver), never Keycloak's
 *       {@code sub} or a value sent by the client. This service does not call User Service.</li>
 *   <li>No cache: a suspension or a module turned off applies on the next query.</li>
 *   <li>Database errors are propagated; they are never turned into a grant.</li>
 * </ul>
 * An isolated check is not atomic with the later modification: sensitive operations must authorize and modify
 * within the same transaction.
 */
@Service
public class CompanyAuthorizationService {

    private final CompanyMembershipRepository memberships;
    private final SubscriptionAccessService subscriptions;
    private final CompanyModuleSwitchRepository modules;

    public CompanyAuthorizationService(CompanyMembershipRepository memberships,
        SubscriptionAccessService subscriptions, CompanyModuleSwitchRepository modules) {
        this.memberships = memberships;
        this.modules = modules;
        this.subscriptions = subscriptions;
    }

    @Transactional(readOnly = true)
    public boolean hasPermission(Long companyId, UUID userId, CompanyPermission permission) {
        validate(companyId, userId);
        requireDefined(permission);
        return findActiveAccess(companyId, userId).map(access -> access.can(permission)).orElse(false);
    }

    @Transactional(readOnly = true)
    public CompanyAccess requirePermission(Long companyId, UUID userId, CompanyPermission permission) {
        validate(companyId, userId);
        requireDefined(permission);
        return require(findActiveAccess(companyId, userId), permission);
    }

    /**
     * Like {@link #requirePermission} but reading the actor's membership with {@code FOR SHARE}: it must be invoked
     * <b>within</b> the write transaction being authorized. A concurrent suspension or role change of the actor
     * waits for the commit, and an already committed one is seen here: the authorization does not become outdated
     * before modifying.
     */
    @Transactional(propagation = org.springframework.transaction.annotation.Propagation.MANDATORY)
    public CompanyAccess requirePermissionLocked(Long companyId, UUID userId, CompanyPermission permission) {
        validate(companyId, userId);
        requireDefined(permission);
        return require(memberships.findByCompanyIdAndUserIdForShare(companyId, userId)
            .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE && membership.getRole() != null
                && membership.getId() != null)
            .map(membership -> toAccess(membership, companyId, userId)), permission);
    }

    /** Authorizes an ACTIVE membership that the use case already locked in its transaction. */
    CompanyAccess requirePermission(CompanyMembership locked, Long companyId, UUID userId, CompanyPermission permission) {
        return require(Optional.of(toAccess(locked, companyId, userId)), permission);
    }

    private static CompanyAccess require(Optional<CompanyAccess> found, CompanyPermission permission) {
        CompanyAccess access = found.orElseThrow(CompanyAuthorizationErrors::denied);
        if (access.can(permission)) {
            return access;
        }
        if (access.readOnly() && CompanyRolePermissions.hasPermission(access.role(), permission)
                && CountryPermissions.includes(access.country(), permission)
                && CompanyModulePermissions.includes(access.disabledModules(), permission)) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, CompanyAuthorizationErrors.READ_ONLY);
        }
        throw CompanyAuthorizationErrors.denied();
    }

    private CompanyAccess toAccess(CompanyMembership membership, Long companyId, UUID userId) {
        var plan = subscriptions.planOf(companyId);
        return new CompanyAccess(membership.getId(), companyId, userId, membership.getRole(),
            subscriptions.isReadOnly(companyId), plan, membership.getCompany().getCountry(),
            CompanyModulePolicy.disabledModules(modules.findChoices(companyId), plan));
    }

    /** ACTIVE access, if it exists, without throwing: for informative decisions (CheckPermissions). */
    @Transactional(readOnly = true)
    public Optional<CompanyAccess> findActiveAccessFor(Long companyId, UUID userId) {
        validate(companyId, userId);
        return findActiveAccess(companyId, userId);
    }

    @Transactional(readOnly = true)
    public CompanyAccess requireActiveMembership(Long companyId, UUID userId) {
        validate(companyId, userId);
        return findActiveAccess(companyId, userId).orElseThrow(CompanyAuthorizationErrors::denied);
    }

    private Optional<CompanyAccess> findActiveAccess(Long companyId, UUID userId) {
        return memberships.findActiveByCompanyIdAndUserId(companyId, userId)
            // Defense in depth: what the query already filters is checked again.
            .filter(membership -> membership.getStatus() == MembershipStatus.ACTIVE && membership.getRole() != null
                && membership.getId() != null)
            .map(membership -> toAccess(membership, companyId, userId));
    }

    private static void validate(Long companyId, UUID userId) {
        if (userId == null) {
            throw CommonErrors.authenticationRequired();
        }
        if (companyId == null || companyId <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
    }

    private static void requireDefined(CompanyPermission permission) {
        // A missing permission is a programming error: it is rejected instead of evaluated.
        Objects.requireNonNull(permission, "permission");
    }
}
