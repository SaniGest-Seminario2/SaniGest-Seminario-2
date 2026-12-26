package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.ReminderSchedule;
import com.sanigest.billing.dtos.SentReminder;
import com.sanigest.billing.entity.ReminderSettings;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Recordatorios de cobro por correo: autoriza ({@code RECEIVABLES_MANAGE}: OWNER, ADMIN y ACCOUNTANT), comprueba el plan y
 * busca el correo del cliente <b>fuera</b> de la transacción; después delega en {@link CollectionReminderService}.
 */
@Component
public class CollectionReminderFacade {

    static final String NOT_IN_PLAN = "plan: Los recordatorios de cobro por correo son del plan Pro";
    static final String NO_EMAIL = "customerId: El cliente no tiene correo. Agrégalo en su ficha";

    static final String INVALID_DAYS = "days: Valor no permitido. Valores: " + ReminderSettings.ALLOWED_DAYS.stream()
        .map(String::valueOf).collect(Collectors.joining(", "));

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final InvoiceSenderClient senders;
    private final CustomerLookupClient customers;
    private final CollectionReminderService service;
    private final ReminderSettingsService settings;
    private final BusinessCalendar calendar;

    public CollectionReminderFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            InvoiceSenderClient senders, CustomerLookupClient customers, CollectionReminderService service,
            ReminderSettingsService settings, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.senders = senders;
        this.customers = customers;
        this.service = service;
        this.settings = settings;
        this.calendar = calendar;
    }

    public SentReminder send(long companyId, UUID invoiceId, boolean includeOverdue, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, BillingPermission.RECEIVABLES_MANAGE.name(), authorization);
        var sender = senders.forReminders(companyId, authorization).orElseThrow(() -> invalid(NOT_IN_PLAN));
        String email = customers.find(companyId, service.customerOf(companyId, invoiceId), authorization)
            .map(InvoiceCustomer::email).orElseThrow(() -> invalid(NO_EMAIL));
        return service.send(companyId, invoiceId, includeOverdue, new InvoiceMailing(email, sender), actor.userId(),
            calendar.today());
    }

    public ReminderSchedule schedule(long companyId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.RECEIVABLES_MANAGE.name(), authorization);
        return new ReminderSchedule(settings.days(companyId), senders.forReminders(companyId, authorization).isPresent());
    }

    /** @param days vacío los desactiva, algo que se puede hacer con cualquier plan */
    public ReminderSchedule updateSchedule(long companyId, List<Integer> days, String authorization) {
        if (!ReminderSettings.ALLOWED_DAYS.containsAll(days)) throw invalid(INVALID_DAYS);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, BillingPermission.RECEIVABLES_MANAGE.name(), authorization);
        boolean included = senders.forReminders(companyId, authorization).isPresent();
        if (!included && !days.isEmpty()) throw invalid(NOT_IN_PLAN);
        return new ReminderSchedule(settings.update(companyId, days, actor.userId(), calendar.today()), included);
    }

    private static ServiceException invalid(String detail) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
    }
}
