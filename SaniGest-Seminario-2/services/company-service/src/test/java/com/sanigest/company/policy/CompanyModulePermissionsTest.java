package com.sanigest.company.policy;

import static com.sanigest.company.enums.permission.CompanyPermission.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.type.CompanyModule;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

class CompanyModulePermissionsTest {

    /** Managing the company is not a module. A new permission is added to its module or here, never forgotten. */
    private static final Set<CompanyPermission> OF_NO_MODULE = EnumSet.of(COMPANY_READ, COMPANY_OWNERSHIP_TRANSFER,
        COMPANY_SETTINGS_READ, COMPANY_SETTINGS_UPDATE, SUBSCRIPTION_READ, SUBSCRIPTION_MANAGE, MEMBERS_READ, MEMBERS_INVITE,
        MEMBERS_UPDATE_ROLE, MEMBERS_UPDATE_STATUS, MEMBERS_REMOVE, INVITATIONS_READ, INVITATIONS_RESEND, INVITATIONS_REVOKE,
        AUDIT_READ);

    @Test
    void everyPermissionBelongsToAModuleOrIsOfTheCompany() {
        var ofModules = Arrays.stream(CompanyModule.values())
            .flatMap(module -> CompanyModulePermissions.getPermissions(module).stream()).collect(Collectors.toSet());
        assertEquals(EnumSet.complementOf(EnumSet.copyOf(OF_NO_MODULE)), ofModules);
    }

    @Test
    void aDisabledModuleTakesItsPermissionsAway() {
        var disabled = Set.of(CompanyModule.ASSISTANT);
        for (var permission : CompanyPermission.values()) {
            assertEquals(permission != ASSISTANT_USE, CompanyModulePermissions.includes(disabled, permission), permission.name());
            assertTrue(CompanyModulePermissions.includes(Set.of(), permission), permission.name());
        }
    }

    @Test
    void aSharedPermissionStaysWhileOneOfItsModulesIsOn() {
        assertTrue(CompanyModulePermissions.includes(Set.of(CompanyModule.WAREHOUSES), INVENTORY_MANAGE));
        assertTrue(CompanyModulePermissions.includes(Set.of(CompanyModule.PRODUCTS), INVENTORY_MANAGE));
        assertFalse(CompanyModulePermissions.includes(Set.of(CompanyModule.PRODUCTS, CompanyModule.WAREHOUSES), INVENTORY_MANAGE));
    }

    /** Managing the company, which is where modules are turned on again, never depends on one. */
    @Test
    void thePermissionsOfTheCompanySurviveEveryModule() {
        var all = EnumSet.allOf(CompanyModule.class);
        for (var permission : OF_NO_MODULE) assertTrue(CompanyModulePermissions.includes(all, permission), permission.name());
    }
}
