package com.sanigest.company.dtos.view;

import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.SubscriptionPlan;

import java.util.List;

/**
 * A module as the company has it.
 *
 * @param locked       the company cannot turn it on or off: it is always on, or its plan does not include it
 * @param plan         the cheapest one that includes it
 * @param requirements modules that are turned on with it, and that turn it off
 */
public record CompanyModuleView(CompanyModule module, boolean enabled, boolean locked, SubscriptionPlan plan,
                                List<CompanyModule> requirements) {}
