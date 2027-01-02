package com.sanigest.company.policy;

import static com.sanigest.company.enums.permission.CompanyPermission.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class CompanyRolePermissionsTest {

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void everyRoleHasAnExplicitNonEmptyPolicy(CompanyRole role) {
        assertFalse(CompanyRolePermissions.getPermissions(role).isEmpty(), role + " without a policy");
        assertTrue(CompanyRolePermissions.hasPermission(role, COMPANY_READ));
        assertTrue(CompanyRolePermissions.hasPermission(role, ASSISTANT_USE));
    }

    @Test
    void ownerHasEveryDefinedPermission() {
        // If a permission is added and not assigned explicitly, this test forces a review.
        assertEquals(EnumSet.allOf(CompanyPermission.class), CompanyRolePermissions.getPermissions(CompanyRole.OWNER));
    }

    @Test
    void ownershipTransferIsExclusiveToOwner() {
        for (var role : CompanyRole.values()) {
            assertEquals(role == CompanyRole.OWNER,
                CompanyRolePermissions.hasPermission(role, COMPANY_OWNERSHIP_TRANSFER), role.name());
        }
    }

    @Test
    void adminHasEverythingExceptOwnerExclusivePermissions() {
        var expected = EnumSet.complementOf(EnumSet.of(COMPANY_OWNERSHIP_TRANSFER, SUBSCRIPTION_MANAGE));
        assertEquals(expected, CompanyRolePermissions.getPermissions(CompanyRole.ADMIN));
    }

    @Test
    void viewerHasExactlyTheAuthorizedReadPermissions() {
        assertEquals(Set.of(COMPANY_READ, CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ, SALES_READ,
                INVOICES_READ, PAYMENTS_READ, PURCHASES_READ, EXPENSES_READ, INVENTORY_READ, FINANCE_READ, RECEIVABLES_READ,
                PAYABLES_READ, REPORTS_READ, INSIGHTS_READ, ASSISTANT_USE, DGII_MODULES),
            CompanyRolePermissions.getPermissions(CompanyRole.VIEWER));
    }

    @Test
    void viewerCannotModifyAnything() {
        var writeSuffixes = Set.of("CREATE", "UPDATE", "DELETE", "CANCEL", "MANAGE", "INVITE", "EXPORT", "RESEND",
            "REVOKE", "ROLE", "STATUS", "REMOVE", "TRANSFER");
        for (var permission : CompanyRolePermissions.getPermissions(CompanyRole.VIEWER)) {
            var suffix = permission.name().substring(permission.name().lastIndexOf('_') + 1);
            assertFalse(writeSuffixes.contains(suffix), permission.name());
        }
        assertFalse(CompanyRolePermissions.hasPermission(CompanyRole.VIEWER, MEMBERS_READ));
    }

    @ParameterizedTest(name = "{0} puede {1}")
    @CsvSource({
        "ADMIN, MEMBERS_INVITE",
        "ADMIN, MEMBERS_UPDATE_ROLE",
        "BILLER, INVOICES_CREATE",
        "BILLER, CUSTOMERS_CREATE",
        "BILLER, INVOICES_RESEND",
        "BILLER, PRICES_OVERRIDE",
        "ADMIN, PRICES_OVERRIDE",
        "OWNER, PRICES_OVERRIDE",
        "CASHIER, PAYMENTS_CREATE",
        "CASHIER, INVOICES_READ",
        // Counter: sells, gives credit and collects.
        "SELLER, INVOICES_CREATE",
        "SELLER, CUSTOMERS_CREATE",
        "SELLER, PRODUCTS_READ",
        "SELLER, PAYMENTS_CREATE",
        "SELLER, RECEIVABLES_READ",
        "CASHIER, RECEIVABLES_READ",
        "PURCHASING_MANAGER, PURCHASES_CREATE",
        "PURCHASING_MANAGER, INVENTORY_MANAGE",
        "ACCOUNTANT, FINANCE_MANAGE",
        "ACCOUNTANT, MONTHS_CLOSE",
        "ADMIN, MONTHS_REOPEN",
        "ACCOUNTANT, PAYABLES_MANAGE",
        // Cash register: seeing everyone's shifts.
        "ACCOUNTANT, CASH_SESSIONS_READ",
        "ADMIN, CASH_SESSIONS_READ",
        "ACCOUNTANT, REPORTS_EXPORT",
        "ACCOUNTANT, AUDIT_READ",
        "ADMIN, AUDIT_READ",
        // Shared permissions: there is no need to accumulate roles to read.
        "CASHIER, PRODUCTS_READ",
        "VIEWER, PRODUCTS_READ",
        "BILLER, SALES_READ",
        "VIEWER, SALES_READ",
    })
    void grants(CompanyRole role, CompanyPermission permission) {
        assertTrue(CompanyRolePermissions.hasPermission(role, permission));
    }

    @ParameterizedTest(name = "{0} no puede {1}")
    @CsvSource({
        "ADMIN, COMPANY_OWNERSHIP_TRANSFER",
        "BILLER, MEMBERS_UPDATE_ROLE",
        "BILLER, MEMBERS_INVITE",
        "BILLER, INVOICES_CANCEL",
        "BILLER, FINANCE_READ",
        // Counter: sees neither the company's sales nor other people's shifts, and does not credit.
        "SELLER, RECEIVABLES_MANAGE",
        "SELLER, SALES_READ",
        "SELLER, CASH_SESSIONS_READ",
        "SELLER, INVOICES_CANCEL",
        "SELLER, PRICES_OVERRIDE",
        "ACCOUNTANT, PRICES_OVERRIDE",
        "SELLER, CUSTOMERS_UPDATE",
        "SELLER, PRODUCTS_UPDATE",
        "SELLER, MEMBERS_INVITE",
        // Cash register: the cashier only sees their shifts (PAYMENTS_CREATE); VIEWER does not see the register.
        "CASHIER, CASH_SESSIONS_READ",
        "CASHIER, AUDIT_READ",
        "VIEWER, AUDIT_READ",
        "VIEWER, CASH_SESSIONS_READ",
        "BILLER, CASH_SESSIONS_READ",
        "CASHIER, MEMBERS_INVITE",
        // Segregation of duties: whoever collects does not invoice, and does not see the whole company's sales.
        "CASHIER, SALES_READ",
        "CASHIER, INVOICES_CREATE",
        "CASHIER, INVOICES_RESEND",
        "ACCOUNTANT, INVOICES_RESEND",
        "BILLER, PAYMENTS_CREATE",
        "PURCHASING_MANAGER, PAYABLES_MANAGE",
        "ACCOUNTANT, SUPPLIERS_CREATE",
        "CASHIER, COMPANY_SETTINGS_UPDATE",
        "PURCHASING_MANAGER, MEMBERS_READ",
        "PURCHASING_MANAGER, FINANCE_MANAGE",
        "ACCOUNTANT, MONTHS_REOPEN",
        "VIEWER, MONTHS_CLOSE",
        "ACCOUNTANT, MEMBERS_UPDATE_ROLE",
        "ACCOUNTANT, MEMBERS_INVITE",
        "VIEWER, PRODUCTS_UPDATE",
        "VIEWER, REPORTS_EXPORT",
        "VIEWER, MEMBERS_INVITE",
    })
    void denies(CompanyRole role, CompanyPermission permission) {
        assertFalse(CompanyRolePermissions.hasPermission(role, permission));
    }

    @Test
    void onlyOwnerAndAdminManageMembersAndInvitations() {
        var memberAdministration = EnumSet.of(MEMBERS_READ, MEMBERS_INVITE, MEMBERS_UPDATE_ROLE, MEMBERS_UPDATE_STATUS,
            MEMBERS_REMOVE, INVITATIONS_READ, INVITATIONS_RESEND, INVITATIONS_REVOKE);
        for (var role : CompanyRole.values()) {
            var expected = role == CompanyRole.OWNER || role == CompanyRole.ADMIN;
            for (var permission : memberAdministration) {
                assertEquals(expected, CompanyRolePermissions.hasPermission(role, permission), role + " " + permission);
            }
        }
    }

    /** Cost and margin are sensitive business information: those who serve the public do not see them. */
    @Test
    void costIsHiddenFromWhoServesTheCounter() {
        for (var role : CompanyRole.values()) {
            boolean frontDesk = role == CompanyRole.BILLER || role == CompanyRole.CASHIER || role == CompanyRole.SELLER;
            assertEquals(!frontDesk, CompanyRolePermissions.hasPermission(role, PRODUCTS_COST_READ), role.name());
        }
    }

    /** The item and purchase forms include the cost: whoever uses them must be able to see it. */
    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void whoeverWritesOrReadsCostsElsewhereCanReadThem(CompanyRole role) {
        for (var permission : EnumSet.of(PRODUCTS_CREATE, PRODUCTS_UPDATE, PURCHASES_READ, PURCHASES_CREATE)) {
            if (CompanyRolePermissions.hasPermission(role, permission)) {
                assertTrue(CompanyRolePermissions.hasPermission(role, PRODUCTS_COST_READ), role + " " + permission);
            }
        }
    }

    /** Writing in a module without being able to read it would leave the screen without a list or record. */
    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void everyWritePermissionComesWithItsRead(CompanyRole role) {
        var granted = CompanyRolePermissions.getPermissions(role);
        for (var permission : granted) {
            var name = permission.name();
            var module = name.substring(0, name.indexOf('_'));
            if (Arrays.stream(CompanyPermission.values())
                .noneMatch(companyPermission -> companyPermission.name().equals(module + "_READ"))) continue;
            assertTrue(granted.contains(CompanyPermission.valueOf(module + "_READ")), role + " " + name);
        }
    }

    /** Other countries have another tax authority: not even the owner sees the DGII's modules. */
    @Test
    void onlyDominicanCompaniesHaveTheDgiiModules() {
        for (var permission : CompanyPermission.values()) {
            assertTrue(CountryPermissions.includes("DO", permission), permission.name());
            for (var country : new String[] {"US", "MX", "do", null}) {
                assertEquals(permission != DGII_MODULES, CountryPermissions.includes(country, permission), country + " " + permission);
            }
        }
    }

    @Test
    void nullRoleOrPermissionNeverGrantsAccess() {
        assertTrue(CompanyRolePermissions.getPermissions(null).isEmpty());
        assertFalse(CompanyRolePermissions.hasPermission(null, COMPANY_READ));
        Arrays.stream(CompanyRole.values())
            .forEach(role -> assertFalse(CompanyRolePermissions.hasPermission(role, null)));
    }

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void returnedPermissionSetsAreImmutable(CompanyRole role) {
        var permissions = CompanyRolePermissions.getPermissions(role);
        assertThrows(UnsupportedOperationException.class, () -> permissions.add(COMPANY_OWNERSHIP_TRANSFER));
        assertThrows(UnsupportedOperationException.class, () -> permissions.remove(COMPANY_READ));
        assertThrows(UnsupportedOperationException.class, permissions::clear);
    }

    @Test
    void settingsAreManagedByOwnerAndAdminAndReadableByTheAccountant() {
        for (var role : CompanyRole.values()) {
            boolean manager = role == CompanyRole.OWNER || role == CompanyRole.ADMIN;
            assertEquals(manager, CompanyRolePermissions.hasPermission(role, COMPANY_SETTINGS_UPDATE), role.name());
            assertEquals(manager || role == CompanyRole.ACCOUNTANT,
                CompanyRolePermissions.hasPermission(role, COMPANY_SETTINGS_READ), role.name());
        }
    }
}
