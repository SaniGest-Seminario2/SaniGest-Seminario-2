package com.sanigest.billing.service;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.SentReminder;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Recordatorios de cobro por correo: autoriza ({@code RECEIVABLES_MANAGE}: OWNER, ADMIN y ACCOUNTANT), comprueba el plan y
 * busca el correo del cliente <b>fuera</b> de la transacción; después delega en {@link CollectionReminderService}.
 */
@Component
public class CollectionReminderFacade {

    static final String NOT_IN_PLAN = "plan: Los recordatorios de cobro por correo son del plan Pro";
    static final String NO_EMAIL = "customerId: El cliente no tiene correo. Agrégalo en su ficha";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final InvoiceSenderClient senders;
    private final CustomerLookupClient customers;
    private final CollectionReminderService service;
    private final BusinessCalendar calendar;

    public CollectionReminderFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            InvoiceSenderClient senders, CustomerLookupClient customers, CollectionReminderService service,
            BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.senders = senders;
        this.customers = customers;
        this.service = service;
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

    private static ServiceException invalid(String detail) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
    }
}
