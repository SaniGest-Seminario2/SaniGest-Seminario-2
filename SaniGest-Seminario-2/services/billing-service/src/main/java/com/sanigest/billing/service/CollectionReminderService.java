package com.sanigest.billing.service;

import com.sanigest.billing.dtos.DueReminder;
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
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Recordatorios de cobro: anota qué cuentas se recordaron y deja el correo en el outbox, en la misma transacción. Sin
 * llamadas remotas (las hacen antes {@link CollectionReminderFacade} y {@link AutomaticReminders}).
 */
@Service
public class CollectionReminderService {

    static final String ALREADY_SENT = "invoiceId: Ya se envió un recordatorio de esta cuenta hoy";
    static final String NO_BALANCE = "invoiceId: La cuenta ya no tiene saldo pendiente";

    private static final Comparator<Invoice> OLDEST_FIRST =
        Comparator.comparing(Invoice::getDueDate).thenComparing(Invoice::getNumber);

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
        lock(companyId, customerId);
        var invoice = receivable(companyId, invoiceId);
        if (invoice.getBalance().signum() == 0) throw invalid(NO_BALANCE);

        var documents = new ArrayList<Invoice>(List.of(invoice));
        if (includeOverdue) {
            overdue(companyId, customerId, today).stream().filter(i -> !i.getId().equals(invoiceId))
                .limit(CollectionReminderEvent.MAX_DOCUMENTS - 1L).forEach(documents::add);
            documents.sort(OLDEST_FIRST);
        }
        var reminded = reminders.findReminded(companyId, today, documents.stream().map(Invoice::getId).toList());
        if (reminded.contains(invoiceId)) throw invalid(ALREADY_SENT);

        return register(invoiceId, documents, reminded, mailing, actorId, today);
    }

    /** Las cuentas a las que les tocó un recordatorio en esos días y aún no lo tienen, por cliente. */
    @Transactional(readOnly = true)
    public List<DueReminder> due(long companyId, List<Integer> offsets, List<LocalDate> days) {
        // Vencimiento → el último de esos días en que le tocaba.
        var scheduled = new HashMap<LocalDate, LocalDate>();
        for (var day : days) {
            for (int offset : offsets) scheduled.merge(day.minusDays(offset), day, (a, b) -> a.isAfter(b) ? a : b);
        }
        var byCustomer = new LinkedHashMap<UUID, Map<UUID, LocalDate>>();
        var found = invoices.findOutstandingDueOn(companyId, scheduled.keySet());
        var accounts = new LinkedHashMap<UUID, LocalDate>();
        found.forEach(i -> accounts.put(i.getId(), scheduled.get(i.getDueDate())));
        accounts.keySet().removeAll(remindedSince(companyId, accounts));
        for (var invoice : found) {
            var day = accounts.get(invoice.getId());
            if (day != null) byCustomer.computeIfAbsent(invoice.getCustomerId(), k -> new LinkedHashMap<>()).put(invoice.getId(), day);
        }
        return byCustomer.entrySet().stream().map(e -> new DueReminder(e.getKey(), e.getValue())).toList();
    }

    /**
     * Envía un solo correo con las cuentas de {@code due} que siguen con saldo y sin recordar; si no queda ninguna, nada. Si no
     * caben, van las más antiguas.
     *
     * @return cuántas cuentas lleva el correo
     */
    @Transactional
    public int sendAutomatic(long companyId, DueReminder due, InvoiceMailing mailing, LocalDate today) {
        lock(companyId, due.customerId());
        var reminded = remindedSince(companyId, due.accounts());
        var documents = invoices.findByCompanyIdAndIdIn(companyId, due.accounts().keySet()).stream()
            .filter(i -> i.isReceivable() && i.getBalance().signum() > 0 && !reminded.contains(i.getId()))
            .sorted(OLDEST_FIRST).limit(CollectionReminderEvent.MAX_DOCUMENTS).toList();
        if (documents.isEmpty()) return 0;
        return register(documents.getFirst().getId(), documents, Set.of(), mailing, null, today).documents();
    }

    /** Las que ya se recordaron el día que les tocaba o después, a mano o de forma automática. */
    private Set<UUID> remindedSince(long companyId, Map<UUID, LocalDate> accounts) {
        if (accounts.isEmpty()) return Set.of();
        return reminders.findByCompanyIdAndInvoiceIdInAndSentOnGreaterThanEqual(companyId, accounts.keySet(),
                Collections.min(accounts.values())).stream()
            .filter(r -> !r.getSentOn().isBefore(accounts.get(r.getInvoiceId())))
            .map(CollectionReminder::getInvoiceId).collect(Collectors.toSet());
    }

    private SentReminder register(UUID invoiceId, List<Invoice> documents, Set<UUID> reminded, InvoiceMailing mailing,
            UUID actorId, LocalDate today) {
        reminders.saveAll(documents.stream().filter(i -> !reminded.contains(i.getId()))
            .map(i -> new CollectionReminder(i, today, actorId, clock.instant())).toList());
        var total = documents.stream().map(Invoice::getBalance).reduce(BigDecimal.ZERO, BigDecimal::add);
        outbox.reminded(invoiceId, documents, total, mailing, today);
        return new SentReminder(mailing.recipientEmail(), documents.size(), total, today);
    }

    private void lock(long companyId, UUID customerId) {
        invoices.lock("collection-reminder-" + companyId + "-" + customerId);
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
