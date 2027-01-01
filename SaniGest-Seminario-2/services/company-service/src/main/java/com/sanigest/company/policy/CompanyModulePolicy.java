package com.sanigest.company.policy;

import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.exceptions.CompanyModuleErrors;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Which modules a company has on, and what switching one drags along. */
public final class CompanyModulePolicy {

    private CompanyModulePolicy() {}

    /**
     * @param choices what the company switched; a module that is not there has its default
     * @param plan    {@code null} if no plan applies
     */
    public static Set<CompanyModule> disabledModules(Map<CompanyModule, Boolean> choices, SubscriptionPlan plan) {
        return Arrays.stream(CompanyModule.values()).filter(module -> !isEnabled(module, choices, plan))
            .collect(Collectors.toCollection(() -> EnumSet.noneOf(CompanyModule.class)));
    }

    private static boolean isEnabled(CompanyModule module, Map<CompanyModule, Boolean> choices, SubscriptionPlan plan) {
        return module.isAlwaysOn() || choices.getOrDefault(module, module.isOnByDefault()) && isInPlan(module, plan)
            && module.requirements().stream().allMatch(requirement -> isEnabled(requirement, choices, plan));
    }

    public static boolean isInPlan(CompanyModule module, SubscriptionPlan plan) {
        return plan == null || plan.includes(module.plan());
    }

    /**
     * The modules that change: turning one on turns on what it needs, and turning it off turns off those that need it.
     *
     * @return empty if it already is that way
     */
    public static Set<CompanyModule> findChanges(CompanyModule module, boolean enabled, Set<CompanyModule> disabledModules) {
        var changes = EnumSet.noneOf(CompanyModule.class);
        if (enabled != disabledModules.contains(module)) return changes;
        changes.add(module);
        var related = enabled ? module.requirements() : Arrays.stream(CompanyModule.values())
            .filter(candidate -> candidate.requirements().contains(module)).collect(Collectors.toSet());
        related.forEach(other -> changes.addAll(findChanges(other, enabled, disabledModules)));
        return changes;
    }

    /** Why the module cannot be switched, if it cannot. Turning off one that the plan no longer includes is allowed. */
    public static Optional<String> findViolation(CompanyModule module, boolean enabled, SubscriptionPlan plan) {
        if (module.isAlwaysOn()) return Optional.of(CompanyModuleErrors.ALWAYS_ON);
        boolean available = isInPlan(module, plan)
            && module.requirements().stream().allMatch(requirement -> isInPlan(requirement, plan));
        return enabled && !available ? Optional.of(CompanyModuleErrors.NOT_IN_PLAN) : Optional.empty();
    }
}
