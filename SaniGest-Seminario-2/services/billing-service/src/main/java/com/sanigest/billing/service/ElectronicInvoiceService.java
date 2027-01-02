package com.sanigest.billing.service;

import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.dtos.integration.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.result.ElectronicInvoiceResult;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.entity.FiscalDocument;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.messaging.outbox.InvoiceMailOutbox;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.repository.ElectronicInvoiceRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.worker.ElectronicInvoiceSender;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Queue of submissions to the DGII in {@code electronic_invoices}. Each method is a short transaction;
 * {@link ElectronicInvoiceSender} calls the provider between {@link #claim} and {@link #record}, outside them.
 */
@Service
public class ElectronicInvoiceService {

    /** Code in place of a message of the DGII, which has not answered: the screens say it in the reader's language. */
    static final String NOT_RESPONDING = "NOT_RESPONDING";
    /** Longer than the maximum time of a call to the provider. */
    private static final Duration LEASE = Duration.ofMinutes(2);

    private final ElectronicInvoiceRepository repository;
    private final InvoiceRepository invoices;
    private final CreditNoteRepository creditNotes;
    private final InvoiceMailOutbox mailOutbox;
    private final ElectronicInvoicing electronic;
    private final Clock clock;
    private final Duration checkInterval;
    private final Duration initialBackoff;
    private final Duration maxBackoff;

    public ElectronicInvoiceService(ElectronicInvoiceRepository repository, InvoiceRepository invoices,
            CreditNoteRepository creditNotes, InvoiceMailOutbox mailOutbox, ElectronicInvoicing electronic, Clock clock,
            @Value("${billing.electronic.check-interval:10s}") Duration checkInterval,
            @Value("${billing.electronic.initial-backoff:15s}") Duration initialBackoff,
            @Value("${billing.electronic.max-backoff:30m}") Duration maxBackoff) {
        this.repository = repository;
        this.invoices = invoices;
        this.creditNotes = creditNotes;
        this.mailOutbox = mailOutbox;
        this.electronic = electronic;
        this.clock = clock;
        this.checkInterval = checkInterval;
        this.initialBackoff = initialBackoff;
        this.maxBackoff = maxBackoff;
    }

    /** In the issue's transaction: an electronic invoice is never left unsent. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerIssued(Invoice invoice, String issuerTaxId, InvoiceMailing mailing) {
        repository.save(new ElectronicInvoice(invoice, issuerTaxId, electronic.simulated(), mailing, now()));
    }

    /** The same for a credit note. It sends no email. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void registerIssued(CreditNote note, String issuerTaxId) {
        repository.save(new ElectronicInvoice(note, issuerTaxId, electronic.simulated(), null, now()));
    }

    /** Those in {@code invoiceIds} (invoices or credit notes) that are electronic. The ids must come from a query already filtered by company. */
    @Transactional(readOnly = true)
    public Map<UUID, ElectronicInvoice> find(Collection<UUID> invoiceIds) {
        return repository.findAllById(invoiceIds).stream()
            .collect(Collectors.toMap(ElectronicInvoice::getInvoiceId, Function.identity()));
    }

    /** {@code null} if it is not electronic. The id must come from a query already filtered by company. */
    @Transactional(readOnly = true)
    public ElectronicInvoice findOne(UUID invoiceId) {
        return repository.findById(invoiceId).orElse(null);
    }

    @Transactional(readOnly = true)
    public List<UUID> findDue(int limit) {
        return repository.findDue(now(), Limit.of(limit));
    }

    /** Takes the submission if it is still pending; empty if another process got there first. */
    @Transactional
    public Optional<ElectronicInvoiceDocument> claim(UUID invoiceId) {
        var row = repository.findForUpdate(invoiceId)
            .filter(electronicInvoice -> electronicInvoice.getNextAttemptAt() != null
                && !electronicInvoice.getNextAttemptAt().isAfter(now()));
        return row.map(electronicInvoice -> {
            electronicInvoice.claim(now().plus(LEASE));
            return new ElectronicInvoiceDocument(electronicInvoice.getIssuerTaxId(), loadDocument(electronicInvoice),
                electronicInvoice.getTrackId());
        });
    }

    /** With the lines loaded: it is used outside the transaction. */
    private FiscalDocument loadDocument(ElectronicInvoice row) {
        if (row.isCreditNote()) {
            var note = creditNotes.findByCompanyIdAndId(row.getCompanyId(), row.getInvoiceId()).orElseThrow();
            note.getLines().size();
            return note;
        }
        var invoice = invoices.findByCompanyIdAndId(row.getCompanyId(), row.getInvoiceId()).orElseThrow();
        invoice.getLines().size();
        return invoice;
    }

    /** Saves the response and, if the DGII accepted it, leaves the customer's email in the outbox. */
    @Transactional
    public void record(UUID invoiceId, ElectronicInvoiceResult result) {
        var row = repository.findForUpdate(invoiceId).orElseThrow();
        if (row.getStatus().isFinal()) {
            return;
        }
        row.record(result, now().plus(checkInterval));
        if (row.getStatus().isAccepted()) {
            var mailing = row.takeMailing();
            if (mailing != null) {
                mailOutbox.appendIssued(invoices.findByCompanyIdAndId(row.getCompanyId(), invoiceId).orElseThrow(),
                    mailing, row);
            }
        }
    }

    /** No answer: it waits twice as long each time, up to {@code max-backoff}. */
    @Transactional
    public void postponeDelivery(UUID invoiceId) {
        var row = repository.findForUpdate(invoiceId).orElseThrow();
        if (row.getStatus().isFinal()) {
            return;
        }
        long factor = 1L << Math.min(Math.max(row.getAttempts() - 1, 0), 20);
        var wait = initialBackoff.multipliedBy(factor);
        row.postpone(NOT_RESPONDING, now().plus(wait.compareTo(maxBackoff) > 0 ? maxBackoff : wait));
    }

    /** PostgreSQL stores microseconds. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
