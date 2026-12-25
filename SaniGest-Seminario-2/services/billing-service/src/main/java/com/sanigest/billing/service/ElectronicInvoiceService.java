package com.sanigest.billing.service;

import com.sanigest.billing.config.ElectronicInvoicing;
import com.sanigest.billing.dtos.ElectronicInvoiceDocument;
import com.sanigest.billing.dtos.ElectronicInvoiceResult;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.entity.ElectronicInvoice;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.FiscalDocument;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.messaging.InvoiceMailOutbox;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.repository.ElectronicInvoiceRepository;
import com.sanigest.billing.repository.InvoiceRepository;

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
 * Cola de envíos a la DGII en {@code electronic_invoices}. Cada método es una transacción corta; la llamada al proveedor
 * la hace {@link ElectronicInvoiceSender} entre {@link #claim} y {@link #record}, fuera de ellas.
 */
@Service
public class ElectronicInvoiceService {

    static final String WAITING = "La DGII no responde. Se reintenta automáticamente";
    /** Más que el tiempo máximo de una llamada al proveedor. */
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

    /** En la transacción de la emisión: una factura electrónica nunca queda sin enviar. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void issued(Invoice invoice, String issuerTaxId, InvoiceMailing mailing) {
        repository.save(new ElectronicInvoice(invoice, issuerTaxId, electronic.simulated(), mailing, now()));
    }

    /** Lo mismo para una nota de crédito. No envía correo. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void issued(CreditNote note, String issuerTaxId) {
        repository.save(new ElectronicInvoice(note, issuerTaxId, electronic.simulated(), null, now()));
    }

    /** Las de {@code invoiceIds} (facturas o notas de crédito) que son electrónicas. Los ids deben venir de una consulta ya filtrada por empresa. */
    @Transactional(readOnly = true)
    public Map<UUID, ElectronicInvoice> find(Collection<UUID> invoiceIds) {
        return repository.findAllById(invoiceIds).stream()
            .collect(Collectors.toMap(ElectronicInvoice::getInvoiceId, Function.identity()));
    }

    @Transactional(readOnly = true)
    public List<UUID> due(int limit) {
        return repository.findDue(now(), Limit.of(limit));
    }

    /** Toma el envío si sigue pendiente; vacío si otro proceso se adelantó. */
    @Transactional
    public Optional<ElectronicInvoiceDocument> claim(UUID invoiceId) {
        var row = repository.findForUpdate(invoiceId)
            .filter(e -> e.getNextAttemptAt() != null && !e.getNextAttemptAt().isAfter(now()));
        return row.map(e -> {
            e.claim(now().plus(LEASE));
            return new ElectronicInvoiceDocument(e.getIssuerTaxId(), document(e), e.getTrackId());
        });
    }

    /** Con las líneas cargadas: se usa fuera de la transacción. */
    private FiscalDocument document(ElectronicInvoice row) {
        if (row.isCreditNote()) {
            var note = creditNotes.findByCompanyIdAndId(row.getCompanyId(), row.getInvoiceId()).orElseThrow();
            note.getLines().size();
            return note;
        }
        var invoice = invoices.findByCompanyIdAndId(row.getCompanyId(), row.getInvoiceId()).orElseThrow();
        invoice.getLines().size();
        return invoice;
    }

    /** Guarda la respuesta y, si la DGII la aceptó, deja en el outbox el correo del cliente. */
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
                mailOutbox.issued(invoices.findByCompanyIdAndId(row.getCompanyId(), invoiceId).orElseThrow(), mailing, row);
            }
        }
    }

    /** Sin respuesta: espera el doble cada vez, hasta {@code max-backoff}. */
    @Transactional
    public void postpone(UUID invoiceId) {
        var row = repository.findForUpdate(invoiceId).orElseThrow();
        if (row.getStatus().isFinal()) {
            return;
        }
        long factor = 1L << Math.min(Math.max(row.getAttempts() - 1, 0), 20);
        var wait = initialBackoff.multipliedBy(factor);
        row.postpone(WAITING, now().plus(wait.compareTo(maxBackoff) > 0 ? maxBackoff : wait));
    }

    /** PostgreSQL guarda microsegundos. */
    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
