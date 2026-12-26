package com.sanigest.billing.service;

import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.ReceivableQuery;
import com.sanigest.billing.dtos.SentReminder;
import com.sanigest.billing.entity.CollectionReminder;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.ReceivableStatusFilter;
import com.sanigest.billing.messaging.CollectionReminderOutbox;
import com.sanigest.billing.repository.CollectionReminderRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.ReceivableSpecifications;
import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recordatorios de cobro: anota qué cuentas se recordaron y deja el correo en el outbox, en la misma transacción. Sin
 * llamadas remotas (las hace {@link CollectionReminderFacade} antes).
 */
@Service
public class CollectionReminderService {

    static final String ALREADY_SENT = "invoiceId: Ya se envió un recordatorio de esta cuenta hoy";
    static final String NO_BALANCE = "invoiceId: La cuenta ya no tiene saldo pendiente";

    private final InvoiceRepository invoices;
    private final CollectionReminderRepository reminders;
    private final CollectionReminderOutbox outbox;
    private final Clock clock;

    public CollectionReminderService(InvoiceRepository invoices, CollectionReminderRepository reminders,
            CollectionReminderOutbox outbox, Clock clock) {
        this.invoices = invoices;
        this.reminders = reminders;
        this.outbox = outbox;
        this.clock = clock;
    }

    /** El cliente de una cuenta por cobrar. @throws ServiceException NOT_FOUND como la ficha de la cuenta */
    @Transactional(readOnly = true)
    public UUID customerOf(long companyId, UUID invoiceId) {
        return receivable(companyId, invoiceId).getCustomerId();
    }

    /**
     * Los envíos al mismo cliente se serializan: dos clics producen un solo correo. Las cuentas que ya se recordaron hoy
     * pueden acompañar a otra, pero no originar un segundo correo.
     *
     * @param includeOverdue añade las demás cuentas vencidas del cliente, de la más antigua a la más reciente
     */
    @Transactional
    public SentReminder send(long companyId, UUID invoiceId, boolean includeOverdue, InvoiceMailing mailing, UUID actorId,
            LocalDate today) {
        var customerId = receivable(companyId, invoiceId).getCustomerId();
        invoices.lock("collection-reminder-" + companyId + "-" + customerId);
        var invoice = receivable(companyId, invoiceId);
        if (invoice.getBalance().signum() == 0) throw invalid(NO_BALANCE);

        var documents = new ArrayList<Invoice>(List.of(invoice));
        if (includeOverdue) {
            overdue(companyId, customerId, today).stream().filter(i -> !i.getId().equals(invoiceId))
                .limit(CollectionReminderEvent.MAX_DOCUMENTS - 1L).forEach(documents::add);
            documents.sort(Comparator.comparing(Invoice::getDueDate).thenComparing(Invoice::getNumber));
        }
        var reminded = reminders.findReminded(companyId, today, documents.stream().map(Invoice::getId).toList());
        if (reminded.contains(invoiceId)) throw invalid(ALREADY_SENT);

        reminders.saveAll(documents.stream().filter(i -> !reminded.contains(i.getId()))
            .map(i -> new CollectionReminder(i, today, actorId, clock.instant())).toList());
        var total = documents.stream().map(Invoice::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        outbox.reminded(invoiceId, documents, total, mailing, today);
        return new SentReminder(mailing.recipientEmail(), documents.size(), total, today);
    }

    private List<Invoice> overdue(long companyId, UUID customerId, LocalDate today) {
        var query = new ReceivableQuery(companyId, 0, CollectionReminderEvent.MAX_DOCUMENTS, null,
            ReceivableStatusFilter.OVERDUE, null, customerId, null, null, false, null, today);
        return invoices.findAll(ReceivableSpecifications.matching(query), PageRequest.of(query.page(), query.size(),
            Sort.by("dueDate", "number", "id"))).getContent();
    }

    private Invoice receivable(long companyId, UUID invoiceId) {
        return invoices.findByCompanyIdAndId(companyId, invoiceId).filter(Invoice::isReceivable)
            .orElseThrow(ReceivableService::notFound);
    }

    private static ServiceException invalid(String detail) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
    }
}
