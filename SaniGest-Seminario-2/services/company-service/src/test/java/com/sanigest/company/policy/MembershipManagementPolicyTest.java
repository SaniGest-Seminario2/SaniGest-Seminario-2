package com.sanigest.company.policy;

import static com.sanigest.company.enums.permission.CompanyRole.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.dtos.view.CompanyAccess;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.EnumSet;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Member administration matrix: nobody manages themselves, the OWNER is protected and one only manages whoever they
 * could have assigned that role to (no escalation).
 */
class MembershipManagementPolicyTest {

    private static final UUID ACTOR = UUID.fromString("a1a1a1a1-0000-4000-8000-000000000001");
    private static final UUID TARGET = UUID.fromString("b2b2b2b2-0000-4000-8000-000000000002");
    private static final EnumSet<CompanyRole> OPERATIONAL = EnumSet.of(BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER);

    private final MembershipManagementPolicy policy = new MembershipManagementPolicy(new CompanyRoleDelegationPolicy());

    @Test
    void ownerManagesEveryoneExceptAnotherOwner() {
        for (CompanyRole target : CompanyRole.values()) {
            assertEquals(target != OWNER, policy.canManageMember(access(OWNER), TARGET, target), target.name());
        }
    }

    @Test
    void adminManagesOnlyOperationalRoles() {
        for (CompanyRole target : CompanyRole.values()) {
            assertEquals(OPERATIONAL.contains(target), policy.canManageMember(access(ADMIN), TARGET, target), target.name());
        }
        assertDenied(() -> policy.requireManageableMember(access(ADMIN), TARGET, ADMIN),
            MembershipManagementPolicy.NOT_MANAGEABLE);
        assertDenied(() -> policy.requireManageableMember(access(ADMIN), TARGET, OWNER),
            MembershipManagementPolicy.OWNER_PROTECTED);
    }

    @ParameterizedTest
    @EnumSource(value = CompanyRole.class, names = {"BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER"})
    void operationalRolesManageNobody(CompanyRole actor) {
        for (CompanyRole target : CompanyRole.values()) {
            assertFalse(policy.canManageMember(access(actor), TARGET, target), actor + "→" + target);
        }
    }

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void nobodyManagesTheirOwnMembership(CompanyRole role) {
        assertFalse(policy.canManageMember(access(role), ACTOR, VIEWER));
        assertDenied(() -> policy.requireManageableMember(access(role), ACTOR, VIEWER),
            MembershipManagementPolicy.SELF_MANAGEMENT);
    }

    @Test
    void roleChangeNeedsAManageableMemberAndADelegableNewRole() {
        policy.requireRoleChange(access(OWNER), TARGET, VIEWER, ADMIN);
        policy.requireRoleChange(access(ADMIN), TARGET, VIEWER, CASHIER);

        // No escalation: an ADMIN neither promotes to ADMIN nor demotes another ADMIN.
        assertDenied(() -> policy.requireRoleChange(access(ADMIN), TARGET, VIEWER, ADMIN), null);
        assertDenied(() -> policy.requireRoleChange(access(ADMIN), TARGET, ADMIN, VIEWER),
            MembershipManagementPolicy.NOT_MANAGEABLE);
        // OWNER is never assigned through a role change: it is a transfer.
        var exception = assertThrows(ServiceException.class,
            () -> policy.requireRoleChange(access(OWNER), TARGET, ADMIN, OWNER));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertDenied(() -> policy.requireRoleChange(access(OWNER), TARGET, OWNER, ADMIN),
            MembershipManagementPolicy.OWNER_PROTECTED);
    }

    @Test
    void invitationsAreManagedOnlyByWhoCouldHaveCreatedThem() {
        policy.requireManageableInvitation(access(OWNER), ADMIN);
        policy.requireManageableInvitation(access(ADMIN), CASHIER);
        assertDenied(() -> policy.requireManageableInvitation(access(ADMIN), ADMIN),
            MembershipManagementPolicy.INVITATION_NOT_MANAGEABLE);
        assertDenied(() -> policy.requireManageableInvitation(access(VIEWER), VIEWER),
            MembershipManagementPolicy.INVITATION_NOT_MANAGEABLE);
        assertDenied(() -> policy.requireManageableInvitation(access(OWNER), null),
            MembershipManagementPolicy.INVITATION_NOT_MANAGEABLE);
    }

    @Test
    void missingInputsAreNeverAllowed() {
        assertFalse(policy.canManageMember(null, TARGET, VIEWER));
        assertFalse(policy.canManageMember(access(OWNER), null, VIEWER));
        assertFalse(policy.canManageMember(access(OWNER), TARGET, null));
    }

    private static CompanyAccess access(CompanyRole role) {
        return new CompanyAccess(UUID.randomUUID(), 1L, ACTOR, role);
    }

    private static void assertDenied(Executable call, String message) {
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        if (message != null) {
            assertEquals(message, exception.getMessage());
        }
    }
}
