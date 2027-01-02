package com.sanigest.company.service;

import com.sanigest.company.dtos.view.CompanyAccess;
import com.sanigest.company.dtos.view.EffectivePermissions;
import com.sanigest.company.dtos.view.MembershipView;
import com.sanigest.company.dtos.view.MyCompanyView;
import com.sanigest.company.dtos.view.PermissionCheck;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanySettings;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.exceptions.CompanyAuthorizationErrors;
import com.sanigest.company.policy.CompanyRolePermissions;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.company.repository.MonthClosingRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.utils.text.Languages;

import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Multi-company queries of the authenticated user and distributed authorization. Read-only and without remote calls:
 * the {@code userId} arrives already resolved by {@code CurrentUserResolver} (never from the client).
 * <p>
 * Every query is scoped to the route's company and to the actor. Without a membership the answer is
 * {@link CompanyAuthorizationService}'s generic denial: it does not reveal whether the company exists.
 */
@Service
public class CompanyQueryService {

    /** Defensive bound of companies per user in a single response (no pagination in the contract). */
    static final int MAX_COMPANIES = 500;
    static final int MAX_CHECKED_PERMISSIONS = 50;

    private final CompanyRepository companies;
    private final CompanyMembershipRepository memberships;
    private final CompanyAuthorizationService authorization;
    private final MonthClosingRepository closings;
    private final CompanySettingsRepository settings;

    public CompanyQueryService(CompanyRepository companies, CompanyMembershipRepository memberships,
            CompanyAuthorizationService authorization, MonthClosingRepository closings,
            CompanySettingsRepository settings) {
        this.companies = companies;
        this.memberships = memberships;
        this.authorization = authorization;
        this.closings = closings;
        this.settings = settings;
    }

    /** Company visible to an ACTIVE member with {@code COMPANY_READ}. */
    @Transactional(readOnly = true)
    public Company getCompany(Long companyId, UUID userId) {
        CompanyAccess access = authorization.requirePermission(companyId, userId, CompanyPermission.COMPANY_READ);
        return companies.findById(access.companyId())
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Company not found"));
    }

    /**
     * Companies in which the user has an ACTIVE or SUSPENDED membership (suspended ones are shown so that the frontend
     * explains why they cannot get in). INACTIVE ones (removed) do not appear. One query with JOIN FETCH and another
     * for the languages, no N+1.
     */
    @Transactional(readOnly = true)
    public List<MyCompanyView> listMyCompanies(UUID userId) {
        Objects.requireNonNull(userId, "userId");
        var found = memberships.findWithCompanyByUserIdAndStatusIn(userId,
            EnumSet.of(MembershipStatus.ACTIVE, MembershipStatus.SUSPENDED), PageRequest.of(0, MAX_COMPANIES));
        var languages = settings.findAllById(found.stream().map(membership -> membership.getCompany().getId()).toList())
            .stream()
            .collect(Collectors.toMap(CompanySettings::getCompanyId, CompanySettings::getLanguage));
        return found.stream()
            .map(membership -> new MyCompanyView(membership.getCompany().getId(), membership.getCompany().getName(),
                membership.getId(), membership.getRole(),
                membership.getStatus(), membership.getCreatedAt(), membership.getCompany().getCountry(),
                languages.getOrDefault(membership.getCompany().getId(),
                    Languages.languageOf(membership.getCompany().getCountry()))))
            .toList();
    }

    /** One's own ACTIVE or SUSPENDED membership. Without a membership (or removed): generic denial. */
    @Transactional(readOnly = true)
    public MembershipView getMyMembership(Long companyId, UUID userId) {
        requireIds(companyId, userId);
        return memberships.findByCompanyIdAndUserId(companyId, userId)
            .filter(membership -> membership.getStatus() != MembershipStatus.INACTIVE)
            .map(membership -> MembershipView.of(membership, companyId))
            .orElseThrow(CompanyAuthorizationErrors::denied);
    }

    /** Effective permissions of the ACTIVE membership (sorted by name). */
    @Transactional(readOnly = true)
    public EffectivePermissions getMyPermissions(Long companyId, UUID userId) {
        CompanyAccess access = authorization.requireActiveMembership(companyId, userId);
        var permissions = CompanyRolePermissions.getPermissions(access.role()).stream().filter(access::can)
            .sorted(Comparator.comparing(Enum::name)).toList();
        return new EffectivePermissions(companyId, access.membershipId(), access.role(), permissions, access.readOnly(),
            access.disabledModules().stream().sorted().toList());
    }

    /**
     * Decides each requested permission for the actor in the company. Without an ACTIVE membership all the
     * decisions are {@code false} and the reason is not given (it does not reveal whether the company exists or
     * there is a suspension). A single query and no cache: a suspension or a role change applies on the next
     * check.
     */
    @Transactional(readOnly = true)
    public PermissionCheck checkPermissions(Long companyId, UUID userId, List<CompanyPermission> requested) {
        if (requested == null || requested.isEmpty() || requested.size() > MAX_CHECKED_PERMISSIONS) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "permissions: permissionsBetween(min=1|max=" + MAX_CHECKED_PERMISSIONS + ")");
        }
        var access = authorization.findActiveAccessFor(companyId, userId);
        var decisions = new LinkedHashMap<CompanyPermission, Boolean>();
        for (CompanyPermission permission : requested) {
            decisions.put(permission, access.map(companyAccess -> companyAccess.can(permission)).orElse(false));
        }
        return new PermissionCheck(access.map(CompanyAccess::role).orElse(null), decisions,
            access.map(CompanyAccess::plan).map(SubscriptionPlan::maxInvoicesPerMonth).orElse(0),
            access.flatMap(companyAccess -> closings.closedThrough(companyId)).orElse(null),
            access.isPresent() && settings.allowsNegativeStock(companyId));
    }

    private static void requireIds(Long companyId, UUID userId) {
        if (userId == null) {
            throw CommonErrors.authenticationRequired();
        }
        if (companyId == null || companyId <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
    }
}
