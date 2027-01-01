package com.sanigest.company.service;

import com.sanigest.company.dtos.view.CompanyModuleView;
import com.sanigest.company.entity.CompanyModuleSwitch;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.type.CompanyModule;
import com.sanigest.company.policy.CompanyModulePolicy;
import com.sanigest.company.repository.CompanyModuleSwitchRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Modules that the company turns on or off. Turning one off hides it and takes its permissions away
 * ({@link CompanyAuthorizationService}); it never deletes data, and whoever listens to events keeps receiving them: turned on
 * again, nothing is missing.
 */
@Service
public class CompanyModuleService {

    private final CompanyModuleSwitchRepository switches;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final SubscriptionAccessService subscriptions;
    private final AuditService audit;
    private final Clock clock;

    public CompanyModuleService(CompanyModuleSwitchRepository switches, CompanyRepository companies,
            CompanyAuthorizationService authorization, SubscriptionAccessService subscriptions, AuditService audit, Clock clock) {
        this.switches = switches;
        this.companies = companies;
        this.authorization = authorization;
        this.subscriptions = subscriptions;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<CompanyModuleView> list(Long companyId, UUID actorId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.COMPANY_SETTINGS_READ);
        return getModules(companyId);
    }

    /** It also turns on what the module needs, or off the ones that need it. Repeating it changes nothing. */
    @Transactional
    public List<CompanyModuleView> update(Long companyId, UUID actorId, CompanyModule module, boolean enabled) {
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.COMPANY_SETTINGS_UPDATE);
        // Two people do not switch modules at once: one could turn off what the other needs.
        companies.findByIdForUpdate(companyId);
        apply(companyId, actorId, module, enabled);
        return getModules(companyId);
    }

    /** What whoever registers the company chose, in the transaction that creates it. The rest stays with its default. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void choose(Long companyId, UUID ownerId, Map<CompanyModule, Boolean> choices) {
        // First the ones turned off: one turned on keeps what it needs.
        choices.entrySet().stream().sorted(Map.Entry.comparingByValue())
            .forEach(choice -> apply(companyId, ownerId, choice.getKey(), choice.getValue()));
    }

    private void apply(Long companyId, UUID actorId, CompanyModule module, boolean enabled) {
        var plan = subscriptions.planOf(companyId);
        CompanyModulePolicy.findViolation(module, enabled, plan).ifPresent(violation -> {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, violation);
        });
        var disabled = CompanyModulePolicy.disabledModules(switches.findChoices(companyId), plan);
        var now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        for (var changed : CompanyModulePolicy.findChanges(module, enabled, disabled)) {
            switches.save(new CompanyModuleSwitch(companyId, changed, enabled, actorId, now));
            audit.record(AuditAction.COMPANY_MODULE_CHANGED, actorId, companyId, null, "MODULE", changed, "enabled=" + enabled);
        }
    }

    private List<CompanyModuleView> getModules(Long companyId) {
        var plan = subscriptions.planOf(companyId);
        var disabled = CompanyModulePolicy.disabledModules(switches.findChoices(companyId), plan);
        return Arrays.stream(CompanyModule.values()).map(module -> new CompanyModuleView(module, !disabled.contains(module),
            module.isAlwaysOn() || !CompanyModulePolicy.isInPlan(module, plan), module.plan(),
            module.requirements().stream().sorted().toList())).toList();
    }
}
