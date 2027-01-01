package com.sanigest.company.policy;

import static com.sanigest.company.enums.type.CompanyModule.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.enums.type.SubscriptionPlan;
import com.sanigest.company.exceptions.CompanyModuleErrors;

import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class CompanyModulePolicyTest {

    private static final Set<CompanyModule> OFF_BY_DEFAULT =
        EnumSet.of(ACCOUNTING, FIXED_ASSETS, BUDGETS, APPROVALS, PAYROLL);

    @Test
    void aCompanyThatSwitchedNothingHasTheDefaults() {
        assertEquals(OFF_BY_DEFAULT, CompanyModulePolicy.disabledModules(Map.of(), null));
        assertEquals(OFF_BY_DEFAULT, CompanyModulePolicy.disabledModules(Map.of(), SubscriptionPlan.BASIC));
    }

    @Test
    void theChoiceOfTheCompanyWinsOverTheDefault() {
        assertEquals(EnumSet.of(POS, FIXED_ASSETS, BUDGETS, APPROVALS, PAYROLL),
            CompanyModulePolicy.disabledModules(Map.of(POS, false, ACCOUNTING, true), null));
    }

    @Test
    void aModuleIsOffWithoutWhatItNeeds() {
        assertTrue(CompanyModulePolicy.disabledModules(Map.of(BUDGETS, true), null).contains(BUDGETS));
        assertFalse(CompanyModulePolicy.disabledModules(Map.of(BUDGETS, true, ACCOUNTING, true), null).contains(BUDGETS));
    }

    @Test
    void turningOnBringsWhatItNeedsAndTurningOffTakesWhatNeedsIt() {
        assertEquals(EnumSet.of(FIXED_ASSETS, ACCOUNTING), CompanyModulePolicy.findChanges(FIXED_ASSETS, true, OFF_BY_DEFAULT));
        assertEquals(EnumSet.of(FIXED_ASSETS),
            CompanyModulePolicy.findChanges(FIXED_ASSETS, true, EnumSet.of(FIXED_ASSETS, BUDGETS)));
        assertEquals(EnumSet.of(ACCOUNTING, FIXED_ASSETS, BUDGETS),
            CompanyModulePolicy.findChanges(ACCOUNTING, false, Set.of()));
        // BUDGETS was already off.
        assertEquals(EnumSet.of(ACCOUNTING, FIXED_ASSETS),
            CompanyModulePolicy.findChanges(ACCOUNTING, false, EnumSet.of(BUDGETS)));
        assertEquals(EnumSet.of(FIXED_ASSETS), CompanyModulePolicy.findChanges(FIXED_ASSETS, false, Set.of()));
    }

    @Test
    void nothingChangesIfItAlreadyIsThatWay() {
        assertTrue(CompanyModulePolicy.findChanges(POS, true, Set.of()).isEmpty());
        assertTrue(CompanyModulePolicy.findChanges(POS, false, EnumSet.of(POS)).isEmpty());
    }

    @ParameterizedTest
    @EnumSource(CompanyModule.class)
    void onlyTheOptionalOnesCanBeSwitched(CompanyModule module) {
        var expected = EnumSet.range(CUSTOMERS, REPORTS).contains(module)
            ? Optional.of(CompanyModuleErrors.ALWAYS_ON) : Optional.empty();
        for (boolean enabled : new boolean[] {true, false}) {
            assertEquals(expected, CompanyModulePolicy.findViolation(module, enabled, SubscriptionPlan.BASIC));
        }
    }

    /** Until the plans are decided every module is in both, so the order of the plans is what is checked. */
    @Test
    void aPlanIncludesWhatTheCheaperOneHas() {
        assertTrue(SubscriptionPlan.PRO.includes(SubscriptionPlan.BASIC));
        assertTrue(SubscriptionPlan.BASIC.includes(SubscriptionPlan.BASIC));
        assertFalse(SubscriptionPlan.BASIC.includes(SubscriptionPlan.PRO));
        for (var module : CompanyModule.values()) {
            assertTrue(CompanyModulePolicy.isInPlan(module, SubscriptionPlan.BASIC), module.name());
            assertTrue(CompanyModulePolicy.isInPlan(module, null), module.name());
        }
    }
}
