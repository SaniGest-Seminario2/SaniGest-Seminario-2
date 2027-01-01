package com.sanigest.company.service;

import com.sanigest.company.dtos.command.UpdateCompanySettingsCommand;
import com.sanigest.company.dtos.integration.InvoiceSenderView;
import com.sanigest.company.dtos.integration.ReminderSenderView;
import com.sanigest.company.dtos.view.CompanySettingsValues;
import com.sanigest.company.dtos.view.CompanySettingsView;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanySettings;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.type.InvoicingMode;
import com.sanigest.company.exceptions.CompanySettingsErrors;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Company settings. No remote calls: the actor arrives resolved by the facade.
 * <ul>
 *   <li>Reading: {@code COMPANY_READ} (every ACTIVE member): the sales and purchase forms use the configured ITBIS, credit
 *   days,
 *       decimals and receipts. It contains no balances. If it was never saved, it returns the default
 *       values with version 0 (the name on invoices is the company's trade name).</li>
 *   <li>Writing: it authorizes with the actor's membership locked and modifies in the same transaction; it locks the
 *   settings
 *       row ({@code FOR UPDATE}) and applies optimistic concurrency with the version the client read. Saving
 *       without changes neither writes nor audits.</li>
 * </ul>
 */
@Service
public class CompanySettingsService {

    private final CompanySettingsRepository settings;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final AuditService audit;
    private final SubscriptionAccessService subscriptions;

    public CompanySettingsService(CompanySettingsRepository settings, CompanyRepository companies,
            CompanyAuthorizationService authorization, AuditService audit, SubscriptionAccessService subscriptions) {
        this.settings = settings;
        this.companies = companies;
        this.authorization = authorization;
        this.audit = audit;
        this.subscriptions = subscriptions;
    }

    @Transactional(readOnly = true)
    public CompanySettingsView get(Long companyId, UUID actorId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.COMPANY_READ);
        return settings.findById(companyId).map(CompanySettingsService::toView).orElseGet(() -> defaultView(companyId));
    }

    @Transactional
    public CompanySettingsView update(Long companyId, UUID actorId, UpdateCompanySettingsCommand command) {
        Objects.requireNonNull(command, "command");
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.COMPANY_SETTINGS_UPDATE);
        var current = settings.findByCompanyIdForUpdate(companyId);

        if (current.isEmpty()) {
            if (command.expectedVersion() != 0) throw CompanySettingsErrors.conflict();
            CompanySettings created;
            try {
                // Immediate flush: if another transaction created it at the same time, the primary key detects it here (409).
                created = settings.saveAndFlush(CompanySettings.create(companyId, command.values(), actorId));
            } catch (DataIntegrityViolationException exception) {
                throw CompanySettingsErrors.conflict();
            }
            recordUpdate(created, actorId);
            return toView(created);
        }

        var existing = current.get();
        if (existing.getVersion() != command.expectedVersion()) throw CompanySettingsErrors.conflict();
        if (existing.toValues().equals(command.values())) {
            return toView(existing);
        }
        existing.replace(command.values(), actorId);
        settings.flush();
        recordUpdate(existing, actorId);
        return toView(existing);
    }

    /**
     * Sender of the invoices. It requires {@code COMPANY_READ} (every ACTIVE member): it only exposes
     * what an invoice shows or needs.
     */
    @Transactional(readOnly = true)
    public InvoiceSenderView invoiceSender(Long companyId, UUID actorId) {
        var access = authorization.requirePermission(companyId, actorId, CompanyPermission.COMPANY_READ);
        // The option is kept when downgrading, but it only has an effect if the plan includes it.
        boolean emailIncluded = access.plan() == null || access.plan().includesInvoiceEmail();
        var company = companies.findById(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Company not found"));
        var values = settings.findById(companyId).map(CompanySettings::toValues)
            .orElseGet(() -> CompanySettingsValues.defaults(company.getName(), company.getCountry()));
        var documents = values.documents();
        return new InvoiceSenderView(companyId, displayName(company, documents), company.getEmail() == null ? "" : company.getEmail(),
            emailIncluded && documents.emailInvoiceOnIssue(), documents.invoiceFooter(), company.getTaxId(),
            values.fiscal().invoicingMode() == InvoicingMode.ELECTRONIC, company.getLegalName(), company.getAddress(),
            company.getMunicipality(), company.getProvince(), documents.quotePrefix(),
            access.plan() == null || access.plan().includesCollectionReminders(),
            access.plan() == null || access.plan().includesBankReconciliation(),
            documents.receiptPrefix(), values.fiscal().enabledReceiptTypes(), documents.showContact(),
            values.general().language());
    }

    /**
     * For the automatic reminders, which have no user: it authorizes nobody, so only
     * {@code CompanyAutomationGrpcService}, closed to other services, uses it.
     *
     * @return empty if the plan does not include them or the subscription is read-only
     */
    @Transactional(readOnly = true)
    public Optional<ReminderSenderView> reminderSender(Long companyId) {
        var company = companies.findById(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Company not found"));
        var plan = subscriptions.planOf(companyId);
        if (subscriptions.isReadOnly(companyId) || (plan != null && !plan.includesCollectionReminders())) {
            return Optional.empty();
        }
        var values = settings.findById(companyId).map(CompanySettings::toValues)
            .orElseGet(() -> CompanySettingsValues.defaults(company.getName(), company.getCountry()));
        return Optional.of(new ReminderSenderView(displayName(company, values.documents()), company.getEmail(), company.getTaxId(),
            values.general().language()));
    }

    private static String displayName(Company company, CompanySettingsValues.Documents documents) {
        return documents.invoiceDisplayName() == null || documents.invoiceDisplayName().isBlank()
            ? company.getName() : documents.invoiceDisplayName();
    }

    private CompanySettingsView defaultView(Long companyId) {
        var company = companies.findById(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Company not found"));
        return new CompanySettingsView(companyId, 0,
            CompanySettingsValues.defaults(company.getName(), company.getCountry()), null, null);
    }

    /** Only the version: the values (balances, names) do not go to the audit. */
    private void recordUpdate(CompanySettings saved, UUID actorId) {
        audit.record(AuditAction.COMPANY_SETTINGS_UPDATED, actorId, saved.getCompanyId(), null, "COMPANY_SETTINGS",
            saved.getCompanyId(), "version=" + saved.getVersion());
    }

    private static CompanySettingsView toView(CompanySettings companySettings) {
        return new CompanySettingsView(companySettings.getCompanyId(), companySettings.getVersion(),
            companySettings.toValues(), companySettings.getUpdatedAt(), companySettings.getUpdatedBy());
    }
}
