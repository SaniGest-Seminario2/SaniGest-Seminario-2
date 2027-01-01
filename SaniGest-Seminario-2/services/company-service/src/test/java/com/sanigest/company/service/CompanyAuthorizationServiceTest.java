package com.sanigest.company.service;

import static com.sanigest.company.enums.permission.CompanyPermission.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.repository.CompanyModuleSwitchRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;

class CompanyAuthorizationServiceTest {

    private static final UUID USER = UUID.fromString("88c969a5-0c6e-483a-a4ae-e92222c1be91");
    private static final long COMPANY = 1L;

    private final CompanyMembershipRepository repository = mock(CompanyMembershipRepository.class);
    private final CompanyModuleSwitchRepository modules = mock(CompanyModuleSwitchRepository.class);
    private final CompanyAuthorizationService service =
        new CompanyAuthorizationService(repository, mock(SubscriptionAccessService.class), modules);

    @ParameterizedTest(name = "{0} + {1} → {2}")
    @CsvSource({
        "OWNER,   COMPANY_OWNERSHIP_TRANSFER,  true",
        "OWNER,   MEMBERS_INVITE,  true",
        "ADMIN,   MEMBERS_INVITE,  true",
        "ADMIN,   COMPANY_OWNERSHIP_TRANSFER,  false",
        "CASHIER, PAYMENTS_CREATE, true",
        "CASHIER, MEMBERS_INVITE,  false",
        "VIEWER,  PRODUCTS_READ,   true",
        "VIEWER,  PRODUCTS_UPDATE, false",
    })
    void evaluatesRolePermissionsForActiveMemberships(CompanyRole role, CompanyPermission permission, boolean granted) {
        givenMembership(COMPANY, role, MembershipStatus.ACTIVE);

        assertEquals(granted, service.hasPermission(COMPANY, USER, permission));
        if (granted) {
            var access = service.requirePermission(COMPANY, USER, permission);
            assertEquals(List.of(access.companyId(), access.userId(), access.role()), List.of(COMPANY, USER, role));
        } else {
            assertDenied(() -> service.requirePermission(COMPANY, USER, permission));
        }
    }

    @Test
    void deniesWithoutMembership() {
        when(repository.findActiveByCompanyIdAndUserId(any(), any())).thenReturn(Optional.empty());

        assertFalse(service.hasPermission(COMPANY, USER, COMPANY_READ));
        assertDenied(() -> service.requirePermission(COMPANY, USER, COMPANY_READ));
        assertDenied(() -> service.requireActiveMembership(COMPANY, USER));
    }

    @ParameterizedTest
    @EnumSource(value = MembershipStatus.class, names = {"SUSPENDED", "INACTIVE"})
    void deniesNonActiveMembershipsEvenIfReturned(MembershipStatus status) {
        // Defense in depth: even if the query returned a membership that is not active, no access is granted.
        givenMembership(COMPANY, CompanyRole.OWNER, status);

        assertFalse(service.hasPermission(COMPANY, USER, COMPANY_READ));
        assertDenied(() -> service.requirePermission(COMPANY, USER, COMPANY_READ));
        assertDenied(() -> service.requireActiveMembership(COMPANY, USER));
    }

    @Test
    void permissionsNeverCrossCompanies() {
        // OWNER in 1, CASHIER in 2, VIEWER in 3, nothing in 4.
        var roles = Map.of(1L, CompanyRole.OWNER, 2L, CompanyRole.CASHIER, 3L, CompanyRole.VIEWER);
        roles.forEach((company, role) -> givenMembership(company, role, MembershipStatus.ACTIVE));
        when(repository.findActiveByCompanyIdAndUserId(4L, USER)).thenReturn(Optional.empty());

        assertTrue(service.hasPermission(1L, USER, MEMBERS_INVITE));
        assertFalse(service.hasPermission(2L, USER, MEMBERS_INVITE));
        assertFalse(service.hasPermission(3L, USER, MEMBERS_INVITE));
        assertFalse(service.hasPermission(4L, USER, MEMBERS_INVITE));
        assertTrue(service.hasPermission(2L, USER, PAYMENTS_CREATE));
        assertFalse(service.hasPermission(3L, USER, PAYMENTS_CREATE));
        assertEquals(CompanyRole.VIEWER, service.requireActiveMembership(3L, USER).role());
    }

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void noRoleHasThePermissionsOfAModuleTurnedOff(CompanyRole role) {
        givenMembership(COMPANY, role, MembershipStatus.ACTIVE);
        givenMembership(2L, role, MembershipStatus.ACTIVE);
        when(modules.findChoices(COMPANY)).thenReturn(Map.of(CompanyModule.ASSISTANT, false));

        assertDenied(() -> service.requirePermission(COMPANY, USER, ASSISTANT_USE));
        assertTrue(service.hasPermission(COMPANY, USER, COMPANY_READ));
        assertTrue(service.hasPermission(2L, USER, ASSISTANT_USE), "The other company keeps it");
    }

    @Test
    void requireActiveMembershipReturnsImmutableAccessContext() {
        var membership = givenMembership(COMPANY, CompanyRole.ACCOUNTANT, MembershipStatus.ACTIVE);

        var access = service.requireActiveMembership(COMPANY, USER);

        assertEquals(membership.getId(), access.membershipId());
        assertEquals(COMPANY, access.companyId());
        assertEquals(USER, access.userId());
        assertEquals(CompanyRole.ACCOUNTANT, access.role());
        assertTrue(access.can(FINANCE_MANAGE));
        assertFalse(access.can(MEMBERS_INVITE));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1})
    void rejectsInvalidCompanyIdWithoutQuerying(long companyId) {
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> service.hasPermission(companyId, USER, COMPANY_READ));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> service.requirePermission(null, USER, COMPANY_READ));
        assertCode(ErrorCode.INVALID_ARGUMENT, () -> service.requireActiveMembership(companyId, USER));
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsMissingActorAsUnauthenticated() {
        assertCode(ErrorCode.UNAUTHENTICATED, () -> service.hasPermission(COMPANY, null, COMPANY_READ));
        assertCode(ErrorCode.UNAUTHENTICATED, () -> service.requirePermission(COMPANY, null, COMPANY_READ));
        assertCode(ErrorCode.UNAUTHENTICATED, () -> service.requireActiveMembership(COMPANY, null));
        verifyNoInteractions(repository);
    }

    @Test
    void rejectsMissingPermissionWithoutGranting() {
        givenMembership(COMPANY, CompanyRole.OWNER, MembershipStatus.ACTIVE);

        assertThrows(NullPointerException.class, () -> service.hasPermission(COMPANY, USER, null));
        assertThrows(NullPointerException.class, () -> service.requirePermission(COMPANY, USER, null));
        verifyNoInteractions(repository);
    }

    @Test
    void deniesMembershipWithoutRole() {
        givenMembership(COMPANY, null, MembershipStatus.ACTIVE);

        assertFalse(service.hasPermission(COMPANY, USER, COMPANY_READ));
        assertDenied(() -> service.requireActiveMembership(COMPANY, USER));
    }

    @Test
    void repositoryFailuresPropagateInsteadOfGrantingAccess() {
        when(repository.findActiveByCompanyIdAndUserId(any(), any()))
            .thenThrow(new DataAccessResourceFailureException("connection refused"));

        assertThrows(DataAccessResourceFailureException.class, () -> service.hasPermission(COMPANY, USER, COMPANY_READ));
        assertThrows(DataAccessResourceFailureException.class,
            () -> service.requirePermission(COMPANY, USER, COMPANY_READ));
    }

    @Test
    void queriesExactlyOnceWithCompanyAndUser() {
        givenMembership(COMPANY, CompanyRole.ADMIN, MembershipStatus.ACTIVE);

        service.requirePermission(COMPANY, USER, MEMBERS_INVITE);

        verify(repository, times(1)).findActiveByCompanyIdAndUserId(COMPANY, USER);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void deniedMessageDoesNotRevealWhetherCompanyOrMembershipExists() {
        when(repository.findActiveByCompanyIdAndUserId(99L, USER)).thenReturn(Optional.empty());
        givenMembership(COMPANY, CompanyRole.VIEWER, MembershipStatus.ACTIVE);

        var missing = assertThrows(ServiceException.class, () -> service.requirePermission(99L, USER, COMPANY_READ));
        var forbidden = assertThrows(ServiceException.class,
            () -> service.requirePermission(COMPANY, USER, COMPANY_SETTINGS_UPDATE));
        assertEquals(missing.getMessage(), forbidden.getMessage());
    }

    private CompanyMembership givenMembership(long companyId, CompanyRole role, MembershipStatus status) {
        var membership = mock(CompanyMembership.class);
        when(membership.getCompany()).thenReturn(mock(Company.class));
        when(membership.getId()).thenReturn(UUID.randomUUID());
        when(membership.getUserId()).thenReturn(USER);
        when(membership.getRole()).thenReturn(role);
        when(membership.getStatus()).thenReturn(status);
        when(repository.findActiveByCompanyIdAndUserId(companyId, USER)).thenReturn(Optional.of(membership));
        return membership;
    }

    private static void assertDenied(Executable call) {
        assertCode(ErrorCode.PERMISSION_DENIED, call);
    }

    private static void assertCode(ErrorCode expected, Executable call) {
        assertEquals(expected, assertThrows(ServiceException.class, call).getCode());
    }
}
