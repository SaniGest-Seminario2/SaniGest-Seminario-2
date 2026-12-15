package com.sanigest.company.entity;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Máquina de estados de la membresía: transiciones válidas, inválidas y protección del OWNER. */
class CompanyMembershipTest {

    private static final UUID USER = UUID.fromString("0b7ad3f4-2f63-4d6c-9a54-0b5b6f0c1a11");

    @Test
    void activeMemberCanBeSuspendedReactivatedAndRemoved() {
        var m = member(CompanyRole.CASHIER);

        m.suspend();
        assertEquals(MembershipStatus.SUSPENDED, m.getStatus());
        m.reactivate();
        assertEquals(MembershipStatus.ACTIVE, m.getStatus());
        m.remove();
        assertEquals(MembershipStatus.INACTIVE, m.getStatus());
    }

    @Test
    void suspendedMemberCanBeRemoved() {
        var m = member(CompanyRole.VIEWER);
        m.suspend();
        m.remove();
        assertEquals(MembershipStatus.INACTIVE, m.getStatus());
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
        var m = member(CompanyRole.CASHIER);
        m.suspend();
        m.changeRole(CompanyRole.BILLER);
        assertEquals(CompanyRole.BILLER, m.getRole());
        assertEquals(MembershipStatus.SUSPENDED, m.getStatus(), "Cambiar el rol no levanta una suspensión");
    }

    @Test
    void onlyARemovedMemberRejoinsAndTakesTheInvitationRole() {
        var m = member(CompanyRole.VIEWER);
        assertInvalid(() -> m.rejoin(CompanyRole.CASHIER));

        m.remove();
        m.rejoin(CompanyRole.ACCOUNTANT);
        assertEquals(MembershipStatus.ACTIVE, m.getStatus());
        assertEquals(CompanyRole.ACCOUNTANT, m.getRole());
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
        var m = member(CompanyRole.VIEWER);
        assertFalse(m.toString().contains(USER.toString()));
    }

    private static CompanyMembership member(CompanyRole role) {
        return new CompanyMembership(mock(Company.class), USER, role);
    }

    private static void assertInvalid(Executable call) {
        var e = assertThrows(ServiceException.class, call);
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
    }
}
