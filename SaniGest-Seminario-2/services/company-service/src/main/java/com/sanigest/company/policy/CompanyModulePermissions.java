package com.sanigest.company.policy;

import static com.sanigest.company.enums.permission.CompanyPermission.*;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.type.CompanyModule;

import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Permissions of each module: a company that turns a module off loses them, whatever the role. As every service asks Company
 * Service, none of them needs to know about modules.
 * <p>
 * A permission of two modules stays while one is on. {@code POS} has none of its own: turning it off only hides its
 * screen. A permission of no module (company, members, subscription) never depends on them.
 */
public final class CompanyModulePermissions {

    private static final Map<CompanyModule, Set<CompanyPermission>> PERMISSIONS = Map.of(
        CompanyModule.CUSTOMERS, EnumSet.of(CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE),
        CompanyModule.PRODUCTS, EnumSet.of(PRODUCTS_READ, PRODUCTS_COST_READ, PRODUCTS_CREATE, PRODUCTS_UPDATE,
            INVENTORY_READ, INVENTORY_MANAGE),
        CompanyModule.WAREHOUSES, EnumSet.of(INVENTORY_READ, INVENTORY_MANAGE),
        CompanyModule.SALES, EnumSet.of(SALES_READ, INVOICES_READ, INVOICES_CREATE, INVOICES_CANCEL, INVOICES_RESEND,
            PRICES_OVERRIDE),
        CompanyModule.PURCHASES, EnumSet.of(SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE, PURCHASES_READ,
            PURCHASES_CREATE, PURCHASES_UPDATE, EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE),
        CompanyModule.CASH_AND_BANKS, EnumSet.of(PAYMENTS_READ, PAYMENTS_CREATE, RECEIVABLES_READ, RECEIVABLES_MANAGE,
            PAYABLES_READ, PAYABLES_MANAGE, FINANCE_READ, FINANCE_MANAGE, CASH_SESSIONS_READ),
        CompanyModule.TAXES, EnumSet.of(DGII_MODULES, MONTHS_CLOSE, MONTHS_REOPEN),
        CompanyModule.REPORTS, EnumSet.of(REPORTS_READ, REPORTS_EXPORT, INSIGHTS_READ),
        CompanyModule.ASSISTANT, EnumSet.of(ASSISTANT_USE));

    private CompanyModulePermissions() {}

    /** The module's permissions; an empty set if it has none of its own. */
    public static Set<CompanyPermission> getPermissions(CompanyModule module) {
        return Set.copyOf(PERMISSIONS.getOrDefault(module, Set.of()));
    }

    /** {@code false} only if the permission belongs to some module and all of its modules are disabled. */
    public static boolean includes(Set<CompanyModule> disabledModules, CompanyPermission permission) {
        var owners = PERMISSIONS.entrySet().stream().filter(entry -> entry.getValue().contains(permission))
            .map(Map.Entry::getKey).toList();
        return owners.isEmpty() || !disabledModules.containsAll(owners);
    }
}
