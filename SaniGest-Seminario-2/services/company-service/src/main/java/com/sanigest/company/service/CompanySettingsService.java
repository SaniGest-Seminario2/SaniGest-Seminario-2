package com.sanigest.company.service;

import com.sanigest.company.dtos.CompanySettingsValues;
import com.sanigest.company.dtos.CompanySettingsView;
import com.sanigest.company.dtos.InvoiceSenderView;
import com.sanigest.company.dtos.ReminderSenderView;
import com.sanigest.company.dtos.UpdateCompanySettingsCommand;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanySettings;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.InvoicingMode;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.repository.CompanySettingsRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Configuración de la empresa. Sin llamadas remotas: el actor llega resuelto por el facade.
 * <ul>
 *   <li>Lectura: {@code COMPANY_READ} (todo miembro ACTIVE): los formularios de venta y compra usan el ITBIS, el plazo, los
 *       decimales y los comprobantes configurados. No contiene saldos. Si nunca se guardó, devuelve los valores por
 *       defecto con versión 0 (el nombre en facturas es el nombre comercial de la empresa).</li>
 *   <li>Escritura: autoriza con la membresía del actor bloqueada y modifica en la misma transacción; bloquea la fila de
 *       configuración ({@code FOR UPDATE}) y aplica concurrencia optimista con la versión que leyó el cliente. Un
 *       guardado sin cambios no escribe ni audita.</li>
 * </ul>
 */
@Service
public class CompanySettingsService {

    static final String VERSION_CONFLICT =
        "La configuración fue modificada por otro usuario; recárgala antes de guardar";

    private final CompanySettingsRepository settings;
    private final CompanyRepository companies;
    private final CompanyAuthorizationService authorization;
    private final AuditTrail audit;
    private final SubscriptionAccess subscriptions;

    public CompanySettingsService(CompanySettingsRepository settings, CompanyRepository companies,
            CompanyAuthorizationService authorization, AuditTrail audit, SubscriptionAccess subscriptions) {
        this.settings = settings;
        this.companies = companies;
        this.authorization = authorization;
        this.audit = audit;
        this.subscriptions = subscriptions;
    }

    @Transactional(readOnly = true)
    public CompanySettingsView get(Long companyId, UUID actorId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.COMPANY_READ);
        return settings.findById(companyId).map(CompanySettingsService::view).orElseGet(() -> defaults(companyId));
    }

    @Transactional
    public CompanySettingsView update(Long companyId, UUID actorId, UpdateCompanySettingsCommand command) {
        Objects.requireNonNull(command, "command");
        authorization.requirePermissionLocked(companyId, actorId, CompanyPermission.COMPANY_SETTINGS_UPDATE);
        var current = settings.findByCompanyIdForUpdate(companyId);

        if (current.isEmpty()) {
            if (command.expectedVersion() != 0) throw conflict();
            CompanySettings created;
            try {
                // Flush inmediato: si otra transacción la creó a la vez, la clave primaria lo detecta aquí (409).
                created = settings.saveAndFlush(CompanySettings.create(companyId, command.values(), actorId));
            } catch (DataIntegrityViolationException e) {
                throw conflict();
            }
            audited(created, actorId);
            return view(created);
        }

        var existing = current.get();
        if (existing.getVersion() != command.expectedVersion()) throw conflict();
        if (existing.toValues().equals(command.values())) {
            return view(existing);
        }
        existing.replace(command.values(), actorId);
        settings.flush();
        audited(existing, actorId);
        return view(existing);
    }

    /**
     * Remitente de las facturas. Exige {@code COMPANY_READ} (todo miembro ACTIVE): expone solo lo que una
     * factura muestra o necesita.
     */
    @Transactional(readOnly = true)
    public InvoiceSenderView invoiceSender(Long companyId, UUID actorId) {
        var access = authorization.requirePermission(companyId, actorId, CompanyPermission.COMPANY_READ);
        // La opción se conserva al bajar de plan, pero solo tiene efecto si el plan la incluye.
        boolean emailIncluded = access.plan() == null || access.plan().includesInvoiceEmail();
        var company = companies.findById(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Empresa no encontrada"));
        var values = settings.findById(companyId).map(CompanySettings::toValues)
            .orElseGet(() -> CompanySettingsValues.defaults(company.getName()));
        var documents = values.documents();
        return new InvoiceSenderView(companyId, displayName(company, documents), company.getEmail() == null ? "" : company.getEmail(),
            emailIncluded && documents.emailInvoiceOnIssue(), documents.invoiceFooter(), company.getTaxId(),
            values.fiscal().invoicingMode() == InvoicingMode.ELECTRONIC, company.getLegalName(), company.getAddress(),
            company.getMunicipality(), company.getProvince(), documents.quotePrefix(),
            access.plan() == null || access.plan().includesCollectionReminders(),
            access.plan() == null || access.plan().includesBankReconciliation(),
            documents.receiptPrefix(), values.fiscal().enabledReceiptTypes(), documents.showContact());
    }

    /**
     * Para los recordatorios automáticos, que no tienen usuario: no autoriza a nadie, así que solo la usa
     * {@code CompanyAutomationGrpcService}, cerrado a otros servicios.
     *
     * @return vacío si el plan no los incluye o la suscripción está en solo lectura
     */
    @Transactional(readOnly = true)
    public Optional<ReminderSenderView> reminderSender(Long companyId) {
        var company = companies.findById(companyId)
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Empresa no encontrada"));
        var plan = subscriptions.planOf(companyId);
        if (subscriptions.isReadOnly(companyId) || (plan != null && !plan.includesCollectionReminders())) {
            return Optional.empty();
        }
        var documents = settings.findById(companyId).map(CompanySettings::toValues)
            .orElseGet(() -> CompanySettingsValues.defaults(company.getName())).documents();
        return Optional.of(new ReminderSenderView(displayName(company, documents), company.getEmail(), company.getTaxId()));
    }

    private static String displayName(Company company, CompanySettingsValues.Documents documents) {
        return documents.invoiceDisplayName() == null || documents.invoiceDisplayName().isBlank()
            ? company.getName() : documents.invoiceDisplayName();
    }

    private CompanySettingsView defaults(Long companyId) {
        String name = companies.findById(companyId).map(c -> c.getName()).orElse("");
        return new CompanySettingsView(companyId, 0, CompanySettingsValues.defaults(name), null, null);
    }

    /** Solo la versión: los valores (saldos, nombres) no van a la auditoría. */
    private void audited(CompanySettings saved, UUID actorId) {
        audit.record(AuditAction.COMPANY_SETTINGS_UPDATED, actorId, saved.getCompanyId(), null, "COMPANY_SETTINGS",
            saved.getCompanyId(), "version=" + saved.getVersion());
    }

    private static CompanySettingsView view(CompanySettings s) {
        return new CompanySettingsView(s.getCompanyId(), s.getVersion(), s.toValues(), s.getUpdatedAt(), s.getUpdatedBy());
    }

    private static ServiceException conflict() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
    }
}
