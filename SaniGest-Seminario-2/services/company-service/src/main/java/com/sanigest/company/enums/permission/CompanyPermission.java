package com.sanigest.company.enums.permission;

/**
 * Catalog of permissions evaluated within a specific company. Declaring permissions of future modules does
 * not mean their operations exist. Creating a company is not a company permission: it is a platform
 * operation that requires no prior membership.
 * <p>
 * When adding a permission, assign it explicitly in {@code CompanyRolePermissions}: no role gets it
 * implicitly.
 */
public enum CompanyPermission {

    // Company
    COMPANY_READ,
    /** Transferring ownership. Exclusive to the OWNER (cannot be delegated). */
    COMPANY_OWNERSHIP_TRANSFER,
    /** Opening the settings screen and the receipt ranges. Any member reads their values. */
    COMPANY_SETTINGS_READ,
    /** Changing the settings. */
    COMPANY_SETTINGS_UPDATE,

    // SaniGest subscription
    SUBSCRIPTION_READ,
    /** Paying, canceling or changing the plan. Exclusive to the OWNER. */
    SUBSCRIPTION_MANAGE,

    // Members
    MEMBERS_READ,
    MEMBERS_INVITE,
    MEMBERS_UPDATE_ROLE,
    /** Suspending and reactivating memberships. */
    MEMBERS_UPDATE_STATUS,
    /** Removing (INACTIVE) a membership. */
    MEMBERS_REMOVE,

    // Invitations
    INVITATIONS_READ,
    INVITATIONS_RESEND,
    INVITATIONS_REVOKE,

    // Customers
    CUSTOMERS_READ,
    CUSTOMERS_CREATE,
    CUSTOMERS_UPDATE,

    // Products
    PRODUCTS_READ,
    /** Seeing cost, profit, margin and stock value. Without it, the record comes without those amounts. */
    PRODUCTS_COST_READ,
    PRODUCTS_CREATE,
    PRODUCTS_UPDATE,

    // Suppliers
    SUPPLIERS_READ,
    SUPPLIERS_CREATE,
    SUPPLIERS_UPDATE,

    // Sales
    SALES_READ,

    // Invoicing
    INVOICES_READ,
    INVOICES_CREATE,
    INVOICES_CANCEL,
    /** Resending a rejected electronic invoice to the DGII. Separate from INVOICES_CREATE: it is kept in read-only. */
    INVOICES_RESEND,
    /** Selling at a price other than the one of the catalog or of the customer's lists. */
    PRICES_OVERRIDE,

    // Payments
    PAYMENTS_READ,
    PAYMENTS_CREATE,

    // Purchases
    PURCHASES_READ,
    PURCHASES_CREATE,
    PURCHASES_UPDATE,

    // Expenses
    EXPENSES_READ,
    EXPENSES_CREATE,
    EXPENSES_UPDATE,

    // Inventory
    INVENTORY_READ,
    INVENTORY_MANAGE,

    // Finance
    FINANCE_READ,
    FINANCE_MANAGE,
    /** Closing a month: nobody records, edits or voids anything dated in it. */
    MONTHS_CLOSE,
    /** Reopening a closed month, with a reason. */
    MONTHS_REOPEN,

    // Accounts receivable
    RECEIVABLES_READ,
    RECEIVABLES_MANAGE,

    // Accounts payable
    PAYABLES_READ,
    PAYABLES_MANAGE,

    // Cash register
    /** Seeing every cashier's cash register shifts. Operating one's own shift requires PAYMENTS_CREATE. */
    CASH_SESSIONS_READ,

    // Reports
    REPORTS_READ,
    /** Sales forecast and alerts. Besides the role, it requires the Pro plan ({@code SubscriptionPlan.includes}). */
    INSIGHTS_READ,
    REPORTS_EXPORT,

    /** Who did what, and when, to the company and its documents. */
    AUDIT_READ,

    /** Asking the assistant. Every role has it: what it answers depends on the permissions of whoever asks. */
    ASSISTANT_USE,

    /**
     * Modules of the Dominican tax authority: formats 606, 607 and 608, IT-1, filed returns, receipt ranges and electronic
     * invoices received. It is required besides each module's own permission, and only Dominican companies have it
     * ({@code CountryPermissions}).
     */
    DGII_MODULES
}
