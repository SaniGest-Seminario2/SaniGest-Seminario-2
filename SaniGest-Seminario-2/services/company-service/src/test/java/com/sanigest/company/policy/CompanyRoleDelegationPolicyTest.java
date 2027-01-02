package com.sanigest.company.policy;

import static com.sanigest.company.enums.permission.CompanyRole.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;

class CompanyRoleDelegationPolicyTest {

    private final CompanyRoleDelegationPolicy policy = new CompanyRoleDelegationPolicy();

    /** The published contract (INVITABLE_ROLES) must match all the roles someone can invite. */
    @Test
    void contractInvitableRolesMatchEveryDelegableRole() {
        var delegable = new java.util.TreeSet<String>();
        for (CompanyRole actor : CompanyRole.values()) {
            policy.getDelegableRoles(actor).forEach(role -> delegable.add(role.name()));
        }
        assertEquals(new java.util.TreeSet<>(CompanyInvitationCreatedEvent.INVITABLE_ROLES), delegable);
        assertFalse(CompanyInvitationCreatedEvent.INVITABLE_ROLES.contains(OWNER.name()));
    }

    @ParameterizedTest
    @EnumSource(value = CompanyRole.class, names = {"ADMIN", "BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER"})
    void ownerCanDelegateEveryRoleExceptOwner(CompanyRole target) {
        assertTrue(policy.canDelegate(OWNER, target));
        assertDoesNotThrow(() -> policy.requireDelegableRole(OWNER, target));
    }

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void nobodyCanDelegateOwner(CompanyRole actor) {
        assertFalse(policy.canDelegate(actor, OWNER));
        var exception = assertThrows(ServiceException.class, () -> policy.requireDelegableRole(actor, OWNER));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
    }

    @Test
    void adminCannotDelegateAdmin() {
        assertFalse(policy.canDelegate(ADMIN, ADMIN));
        var exception = assertThrows(ServiceException.class, () -> policy.requireDelegableRole(ADMIN, ADMIN));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        assertEquals(CompanyRoleDelegationPolicy.DELEGATION_DENIED, exception.getMessage());
    }

    @ParameterizedTest
    @EnumSource(value = CompanyRole.class, names = {"BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER"})
    void adminCanDelegateOperationalRoles(CompanyRole target) {
        assertTrue(policy.canDelegate(ADMIN, target));
        assertDoesNotThrow(() -> policy.requireDelegableRole(ADMIN, target));
    }

    @ParameterizedTest
    @EnumSource(value = CompanyRole.class, names = {"BILLER", "CASHIER", "SELLER", "PURCHASING_MANAGER", "ACCOUNTANT", "VIEWER"})
    void operationalRolesCannotDelegateAnything(CompanyRole actor) {
        assertEquals(Set.of(), policy.getDelegableRoles(actor));
        for (CompanyRole target : EnumSet.complementOf(EnumSet.of(OWNER))) {
            assertFalse(policy.canDelegate(actor, target));
            var exception = assertThrows(ServiceException.class, () -> policy.requireDelegableRole(actor, target));
            assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        }
    }

    @Test
    void exactDelegableSets() {
        assertEquals(Set.of(ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER), policy.getDelegableRoles(OWNER));
        assertEquals(Set.of(BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER), policy.getDelegableRoles(ADMIN));
    }

    @Test
    void onlyOwnerCanDelegateAdmin() {
        for (CompanyRole actor : CompanyRole.values()) {
            assertEquals(actor == OWNER, policy.canDelegate(actor, ADMIN), actor.name());
        }
    }

    @ParameterizedTest
    @NullSource
    void nullActorDelegatesNothing(CompanyRole actor) {
        assertEquals(Set.of(), policy.getDelegableRoles(actor));
        for (CompanyRole target : CompanyRole.values()) {
            assertFalse(policy.canDelegate(actor, target));
        }
        var exception = assertThrows(ServiceException.class, () -> policy.requireDelegableRole(actor, VIEWER));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
    }

    @Test
    void nullTargetIsRejected() {
        assertFalse(policy.canDelegate(OWNER, null));
        var exception = assertThrows(ServiceException.class, () -> policy.requireDelegableRole(OWNER, null));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
    }

    @Test
    void everyRoleHasAnExplicitPolicyEntry() {
        // A new role inherits nothing: it must be declared explicitly (here, at least, with an empty set).
        for (CompanyRole actor : CompanyRole.values()) {
            assertNotNull(policy.getDelegableRoles(actor), actor.name());
        }
    }

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void returnedSetsAreImmutable(CompanyRole actor) {
        var roles = policy.getDelegableRoles(actor);
        assertThrows(UnsupportedOperationException.class, () -> roles.add(VIEWER));
        assertThrows(UnsupportedOperationException.class, () -> roles.clear());
    }
}
