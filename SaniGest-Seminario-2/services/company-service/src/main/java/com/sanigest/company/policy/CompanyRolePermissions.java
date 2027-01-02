package com.sanigest.company.policy;

import static com.sanigest.company.enums.permission.CompanyPermission.*;

import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

/**
 * Static, immutable policy of permissions per company role (RBAC). No infrastructure dependencies.
 * <p>
 * Each permission is assigned explicitly: neither {@code EnumSet.allOf} nor the enum's order is used, so a new
 * permission is not granted to any role until it is reviewed. Everything not assigned is denied.
 * <p>
 * The matrix only answers "can this role run this action?". The invariants about the target role (for example,
 * that ADMIN cannot assign OWNER) belong to each use case.
 */
public final class CompanyRolePermissions {

    private static final Set<CompanyPermission> READ_ONLY = EnumSet.of(
        COMPANY_READ, CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ, SALES_READ, INVOICES_READ,
        PAYMENTS_READ, PURCHASES_READ, EXPENSES_READ, INVENTORY_READ, FINANCE_READ, RECEIVABLES_READ, PAYABLES_READ, REPORTS_READ,
        INSIGHTS_READ, ASSISTANT_USE, DGII_MODULES);

    private static final Set<CompanyPermission> ADMIN_PERMISSIONS = EnumSet.of(
        COMPANY_READ, COMPANY_SETTINGS_READ, COMPANY_SETTINGS_UPDATE, SUBSCRIPTION_READ,
        MEMBERS_READ, MEMBERS_INVITE, MEMBERS_UPDATE_ROLE, MEMBERS_UPDATE_STATUS, MEMBERS_REMOVE,
        INVITATIONS_READ, INVITATIONS_RESEND, INVITATIONS_REVOKE,
        CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE,
        PRODUCTS_READ, PRODUCTS_COST_READ, PRODUCTS_CREATE, PRODUCTS_UPDATE,
        SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE,
        SALES_READ,
        INVOICES_READ, INVOICES_CREATE, INVOICES_CANCEL, INVOICES_RESEND, PRICES_OVERRIDE,
        PAYMENTS_READ, PAYMENTS_CREATE,
        PURCHASES_READ, PURCHASES_CREATE, PURCHASES_UPDATE,
        EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE,
        INVENTORY_READ, INVENTORY_MANAGE,
        FINANCE_READ, FINANCE_MANAGE, MONTHS_CLOSE, MONTHS_REOPEN,
        RECEIVABLES_READ, RECEIVABLES_MANAGE,
        PAYABLES_READ, PAYABLES_MANAGE,
        CASH_SESSIONS_READ,
        REPORTS_READ, INSIGHTS_READ, REPORTS_EXPORT, AUDIT_READ, ASSISTANT_USE, DGII_MODULES);

    /**
     * The only things allowed with an expired subscription: querying, exporting, paying and making valid an already
     * issued invoice that the DGII rejected (correcting the customer and resending it). The assistant opens to say that it
     * answers again when the company pays. Explicit, like the rest of the policy: a new permission stays blocked until it is
     * reviewed.
     */
    private static final Set<CompanyPermission> ALLOWED_WHEN_READ_ONLY = Set.copyOf(EnumSet.of(
        COMPANY_READ, COMPANY_SETTINGS_READ, SUBSCRIPTION_READ, SUBSCRIPTION_MANAGE, MEMBERS_READ, INVITATIONS_READ,
        CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ, SALES_READ, INVOICES_READ, PAYMENTS_READ,
        PURCHASES_READ, EXPENSES_READ, INVENTORY_READ, FINANCE_READ, RECEIVABLES_READ, PAYABLES_READ,
        CASH_SESSIONS_READ, REPORTS_READ, REPORTS_EXPORT,
        CUSTOMERS_UPDATE, INVOICES_RESEND, AUDIT_READ, ASSISTANT_USE, DGII_MODULES));

    private static final Map<CompanyRole, Set<CompanyPermission>> POLICY = build();

    private CompanyRolePermissions() {}

    private static Map<CompanyRole, Set<CompanyPermission>> build() {
        var policy = new EnumMap<CompanyRole, Set<CompanyPermission>>(CompanyRole.class);

        // OWNER: everything ADMIN has plus COMPANY_OWNERSHIP_TRANSFER and SUBSCRIPTION_MANAGE, which are exclusive.
        var owner = EnumSet.copyOf(ADMIN_PERMISSIONS);
        owner.add(COMPANY_OWNERSHIP_TRANSFER);
        owner.add(SUBSCRIPTION_MANAGE);
        policy.put(CompanyRole.OWNER, owner);

        policy.put(CompanyRole.ADMIN, ADMIN_PERMISSIONS);

        policy.put(CompanyRole.BILLER, EnumSet.of(
            COMPANY_READ,
            CUSTOMERS_READ, CUSTOMERS_CREATE, CUSTOMERS_UPDATE,
            PRODUCTS_READ, INVENTORY_READ,
            SALES_READ,
            INVOICES_READ, INVOICES_CREATE, INVOICES_RESEND, PRICES_OVERRIDE,
            PAYMENTS_READ, RECEIVABLES_READ, ASSISTANT_USE));

        // The cashier collects: they look up the invoice and record the payment. They do not invoice (BILLER does) or see how
        // much the company sells.
        policy.put(CompanyRole.CASHIER, EnumSet.of(
            COMPANY_READ,
            CUSTOMERS_READ, PRODUCTS_READ, INVENTORY_READ,
            INVOICES_READ,
            PAYMENTS_READ, PAYMENTS_CREATE,
            RECEIVABLES_READ, ASSISTANT_USE));

        // The counter salesperson sells, gives credit and collects in their own shift: CASHIER's permissions plus
        // invoicing. They do not change prices or see how much the company sells. CUSTOMERS_CREATE: they register whoever they give credit
        // to, and the first sale creates the "Consumidor final" record.
        policy.put(CompanyRole.SELLER, EnumSet.of(
            COMPANY_READ,
            CUSTOMERS_READ, CUSTOMERS_CREATE,
            PRODUCTS_READ, INVENTORY_READ,
            INVOICES_READ, INVOICES_CREATE,
            PAYMENTS_READ, PAYMENTS_CREATE,
            RECEIVABLES_READ, ASSISTANT_USE));

        policy.put(CompanyRole.PURCHASING_MANAGER, EnumSet.of(
            COMPANY_READ,
            PRODUCTS_READ, PRODUCTS_COST_READ, PRODUCTS_CREATE, PRODUCTS_UPDATE,
            SUPPLIERS_READ, SUPPLIERS_CREATE, SUPPLIERS_UPDATE,
            PURCHASES_READ, PURCHASES_CREATE, PURCHASES_UPDATE,
            INVENTORY_READ, INVENTORY_MANAGE,
            PAYABLES_READ, ASSISTANT_USE, DGII_MODULES));

        // The accountant looks at the settings (ITBIS, receipts), but does not change them. They close months
        // and do not
        // reopen them: changing what was already declared is decided by whoever manages the company.
        policy.put(CompanyRole.ACCOUNTANT, EnumSet.of(
            COMPANY_READ, COMPANY_SETTINGS_READ,
            CUSTOMERS_READ, PRODUCTS_READ, PRODUCTS_COST_READ, SUPPLIERS_READ,
            SALES_READ, INVOICES_READ, PAYMENTS_READ, PURCHASES_READ,
            EXPENSES_READ, EXPENSES_CREATE, EXPENSES_UPDATE,
            INVENTORY_READ,
            FINANCE_READ, FINANCE_MANAGE, MONTHS_CLOSE,
            RECEIVABLES_READ, RECEIVABLES_MANAGE,
            PAYABLES_READ, PAYABLES_MANAGE,
            CASH_SESSIONS_READ,
            REPORTS_READ, INSIGHTS_READ, REPORTS_EXPORT, AUDIT_READ, ASSISTANT_USE, DGII_MODULES));

        policy.put(CompanyRole.VIEWER, READ_ONLY);

        // Immutable copies: neither the map nor the sets can be modified from outside.
        var immutable = new EnumMap<CompanyRole, Set<CompanyPermission>>(CompanyRole.class);
        policy.forEach((role, permissions) -> immutable.put(role, Set.copyOf(permissions)));
        return Map.copyOf(immutable);
    }

    /** The role's permissions; an empty, immutable set if the role is null or has no policy. */
    public static Set<CompanyPermission> getPermissions(CompanyRole role) {
        if (role == null) return Set.of();
        return POLICY.getOrDefault(role, Set.of());
    }

    /** {@code true} if the permission is still available with the company in read-only. */
    public static boolean allowedWhenReadOnly(CompanyPermission permission) {
        return ALLOWED_WHEN_READ_ONLY.contains(permission);
    }

    /** {@code true} only if the permission is explicitly assigned to the role. */
    public static boolean hasPermission(CompanyRole role, CompanyPermission permission) {
        return permission != null && getPermissions(role).contains(permission);
    }
}
