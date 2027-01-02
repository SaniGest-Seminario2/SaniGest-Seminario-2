package com.sanigest.company.enums.type;

import java.util.Set;

/**
 * Parts of SaniGest that a company sees or hides. It is stored as text in {@code company_modules}: a new value requires a
 * migration that extends the CHECK {@code ck_company_modules_module}. Its permissions are in
 * {@code CompanyModulePermissions}.
 * <p>
 * {@code ACCOUNTING}, {@code FIXED_ASSETS}, {@code BUDGETS}, {@code APPROVALS} and {@code PAYROLL} do not exist yet: the screens
 * offer each one when it does.
 */
public enum CompanyModule {
    CUSTOMERS(Initial.ALWAYS_ON),
    PRODUCTS(Initial.ALWAYS_ON),
    SALES(Initial.ALWAYS_ON),
    PURCHASES(Initial.ALWAYS_ON),
    CASH_AND_BANKS(Initial.ALWAYS_ON),
    TAXES(Initial.ALWAYS_ON),
    REPORTS(Initial.ALWAYS_ON),
    POS(Initial.ON),
    WAREHOUSES(Initial.ON),
    ACCOUNTING(Initial.OFF),
    FIXED_ASSETS(Initial.OFF, ACCOUNTING),
    BUDGETS(Initial.OFF, ACCOUNTING),
    APPROVALS(Initial.OFF),
    PAYROLL(Initial.OFF),
    ASSISTANT(Initial.ON);

    /** How a module is in a company that never switched it. */
    private enum Initial { ALWAYS_ON, ON, OFF }

    private final Initial initial;
    private final Set<CompanyModule> requirements;

    CompanyModule(Initial initial, CompanyModule... requirements) {
        this.initial = initial;
        this.requirements = Set.of(requirements);
    }

    /** No company can turn it off. */
    public boolean isAlwaysOn() { return initial == Initial.ALWAYS_ON; }

    public boolean isOnByDefault() { return initial != Initial.OFF; }

    /** Modules without which this one does not work. */
    public Set<CompanyModule> requirements() { return requirements; }

    /** The cheapest plan that includes it. Until the plans are decided, every module is in both. */
    public SubscriptionPlan plan() { return SubscriptionPlan.BASIC; }
}
