package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.view.ReminderSchedule;
import com.sanigest.billing.dtos.view.SentReminder;
import com.sanigest.billing.entity.ReminderSettings;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.CollectionReminderErrors;
import com.sanigest.billing.service.CollectionReminderService;
import com.sanigest.billing.service.ReminderSettingsService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Payment reminders by email: it authorizes ({@code RECEIVABLES_MANAGE}: OWNER, ADMIN and ACCOUNTANT), checks the plan and
 * looks up the customer's email <b>outside</b> the transaction; then it delegates to {@link CollectionReminderService}.
 */
@Component
public class CollectionReminderFacade {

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
        var sender = senders.forReminders(companyId, authorization)
            .orElseThrow(() -> invalidArgument(CollectionReminderErrors.NOT_IN_PLAN));
        String email = customers.find(companyId, service.customerOf(companyId, invoiceId), authorization)
            .map(InvoiceCustomer::email).orElseThrow(() -> invalidArgument(CollectionReminderErrors.NO_EMAIL));
        return service.send(companyId, invoiceId, includeOverdue, new InvoiceMailing(email, sender), actor.userId(),
            calendar.today());
    }

    public ReminderSchedule schedule(long companyId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.RECEIVABLES_MANAGE.name(), authorization);
        return new ReminderSchedule(settings.getReminderDays(companyId),
            senders.forReminders(companyId, authorization).isPresent());
    }

    /** @param days empty turns them off, which can be done on any plan */
    public ReminderSchedule updateSchedule(long companyId, List<Integer> days, String authorization) {
        if (!ReminderSettings.ALLOWED_DAYS.containsAll(days)) throw invalidArgument(CollectionReminderErrors.INVALID_DAYS);
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, BillingPermission.RECEIVABLES_MANAGE.name(), authorization);
        boolean included = senders.forReminders(companyId, authorization).isPresent();
        if (!included && !days.isEmpty()) throw invalidArgument(CollectionReminderErrors.NOT_IN_PLAN);
        return new ReminderSchedule(settings.update(companyId, days, actor.userId(), calendar.today()), included);
    }

    private static ServiceException invalidArgument(String detail) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
    }
}
