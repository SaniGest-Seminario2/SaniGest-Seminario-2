package com.sanigest.gateway.dtos.company;

import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

/**
 * A module as the company has it.
 *
 * @param locked       it cannot be switched: it is always on, or the company's plan does not include it
 * @param plan         the cheapest one that includes it
 * @param requirements modules that are turned on with it, and that turn it off
 */
public record CompanyModuleBody(
    @AllowedValues({"CUSTOMERS", "PRODUCTS", "SALES", "PURCHASES", "CASH_AND_BANKS", "TAXES", "REPORTS", "POS", "WAREHOUSES",
        "ACCOUNTING", "FIXED_ASSETS", "BUDGETS", "APPROVALS", "PAYROLL", "ASSISTANT"}) String module,
    boolean enabled,
    boolean locked,
    @AllowedValues({"BASIC", "PRO"}) String plan,
    List<String> requirements
) {}
