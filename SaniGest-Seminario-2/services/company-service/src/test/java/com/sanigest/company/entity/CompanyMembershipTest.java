package com.sanigest.company.entity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** State machine of the membership: valid and invalid transitions and OWNER protection. */
class CompanyMembershipTest {

    private static final UUID USER = UUID.fromString("0b7ad3f4-2f63-4d6c-9a54-0b5b6f0c1a11");

    @Test
    void activeMemberCanBeSuspendedReactivatedAndRemoved() {
        var membership = member(CompanyRole.CASHIER);

        membership.suspend();
        assertEquals(MembershipStatus.SUSPENDED, membership.getStatus());
        membership.reactivate();
        assertEquals(MembershipStatus.ACTIVE, membership.getStatus());
        membership.remove();
        assertEquals(MembershipStatus.INACTIVE, membership.getStatus());
    }

    @Test
    void suspendedMemberCanBeRemoved() {
        var membership = member(CompanyRole.VIEWER);
        membership.suspend();
        membership.remove();
        assertEquals(MembershipStatus.INACTIVE, membership.getStatus());
    }

    @Test
    void invalidTransitionsAreRejectedWithoutChangingTheState() {
        var active = member(CompanyRole.CASHIER);
        assertInvalid(active::reactivate);
        assertEquals(MembershipStatus.ACTIVE, active.getStatus());

        var suspended = member(CompanyRole.CASHIER);
        suspended.suspend();
        assertInvalid(suspended::suspend);
        assertEquals(MembershipStatus.SUSPENDED, suspended.getStatus());

        var removed = member(CompanyRole.CASHIER);
        removed.remove();
        assertInvalid(removed::remove);
        assertInvalid(removed::suspend);
        assertInvalid(removed::reactivate);
        assertInvalid(() -> removed.changeRole(CompanyRole.VIEWER));
        assertEquals(MembershipStatus.INACTIVE, removed.getStatus());
        assertEquals(CompanyRole.CASHIER, removed.getRole());
    }

    @Test
    void ownerIsNeverSuspendedRemovedOrChangedOutsideATransfer() {
        var owner = member(CompanyRole.OWNER);

        assertThrows(IllegalStateException.class, owner::suspend);
        assertThrows(IllegalStateException.class, owner::remove);
        assertThrows(IllegalStateException.class, () -> owner.changeRole(CompanyRole.ADMIN));
        assertEquals(CompanyRole.OWNER, owner.getRole());
        assertEquals(MembershipStatus.ACTIVE, owner.getStatus());
    }

    @Test
    void ownerRoleCannotBeAssignedByRoleChangeOrRejoin() {
        var admin = member(CompanyRole.ADMIN);
        assertThrows(IllegalStateException.class, () -> admin.changeRole(CompanyRole.OWNER));
        assertEquals(CompanyRole.ADMIN, admin.getRole());

        var removed = member(CompanyRole.VIEWER);
        removed.remove();
        assertThrows(IllegalStateException.class, () -> removed.rejoin(CompanyRole.OWNER));
        assertEquals(MembershipStatus.INACTIVE, removed.getStatus());
    }

    @Test
    void roleChangeKeepsTheStatusOfASuspendedMember() {
        var membership = member(CompanyRole.CASHIER);
        membership.suspend();
        membership.changeRole(CompanyRole.BILLER);
        assertEquals(CompanyRole.BILLER, membership.getRole());
        assertEquals(MembershipStatus.SUSPENDED, membership.getStatus(),
            "Changing the role does not lift a suspension");
    }

    @Test
    void onlyARemovedMemberRejoinsAndTakesTheInvitationRole() {
        var membership = member(CompanyRole.VIEWER);
        assertInvalid(() -> membership.rejoin(CompanyRole.CASHIER));

        membership.remove();
        membership.rejoin(CompanyRole.ACCOUNTANT);
        assertEquals(MembershipStatus.ACTIVE, membership.getStatus());
        assertEquals(CompanyRole.ACCOUNTANT, membership.getRole());
    }

    @Test
    void transferDemotesTheActiveOwnerToAdminAndPromotesAnActiveMember() {
        var owner = member(CompanyRole.OWNER);
        var target = member(CompanyRole.ACCOUNTANT);

        owner.demoteFromOwner();
        target.promoteToOwner();

        assertEquals(CompanyRole.ADMIN, owner.getRole());
        assertEquals(CompanyRole.OWNER, target.getRole());
    }

    @Test
    void transferPreconditions() {
        assertThrows(IllegalStateException.class, () -> member(CompanyRole.ADMIN).demoteFromOwner());
        assertThrows(IllegalStateException.class, () -> member(CompanyRole.OWNER).promoteToOwner());

        var suspended = member(CompanyRole.ADMIN);
        suspended.suspend();
        assertInvalid(suspended::promoteToOwner);
        assertEquals(CompanyRole.ADMIN, suspended.getRole());
    }

    @Test
    void toStringHasNoPersonalData() {
        var membership = member(CompanyRole.VIEWER);
        assertFalse(membership.toString().contains(USER.toString()));
    }

    private static CompanyMembership member(CompanyRole role) {
        return new CompanyMembership(mock(Company.class), USER, role);
    }

    private static void assertInvalid(Executable call) {
        var exception = assertThrows(ServiceException.class, call);
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
    }
}
