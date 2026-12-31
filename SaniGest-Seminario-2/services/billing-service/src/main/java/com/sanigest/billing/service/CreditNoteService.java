package com.sanigest.billing.service;

import com.sanigest.billing.dtos.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.InvoiceIssuer;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.CreditNoteLine;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.ElectronicStatus;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.billing.messaging.InvoiceStockOutbox;
import com.sanigest.billing.messaging.SaleRecordedOutbox;
import com.sanigest.billing.policy.TaxRules;
import com.sanigest.billing.repository.CreditNoteNumberSequence;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.repository.ElectronicInvoiceRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.NcfSequence;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Credit notes. No remote calls: {@link CreditNoteFacade} resolves identity, authorization and company data. The
 * note, its NCF, the invoice's balance, the refund (which is read as an expense, see {@code Movement}), the stock
 * and the sale for analytics are written together or nothing is written.
 */
@Service
public class CreditNoteService {

    public static final String NOT_FOUND = "The credit note does not exist in the company";
    static final String VERSION_CONFLICT = "The invoice changed";
    static final String DRAFT = "invoiceId: creditNoteDraft";
    static final String NOT_ACCEPTED =
        "invoiceId: creditNoteNotAccepted";
    static final String UNKNOWN_LINE = "creditNoteUnknownLine";
    static final String ONLY_LEFT = "creditNoteOnlyLeft(quantity=%s)";
    static final String NO_AMOUNT = "lines: creditNoteNoAmount";
    static final String REFUND_REQUIRED = "requiredInvoicePartlyPaid";
    static final String NO_REFUND = "creditNoteNoRefund";
    static final String NOT_REJECTED = "Only a credit note rejected by the DGII can be resent";

    private final CreditNoteRepository repository;
    private final InvoiceRepository invoices;
    private final CreditNoteNumberSequence numbers;
    private final NcfSequence ncfs;
    private final ElectronicInvoiceRepository electronicRepository;
    private final ElectronicInvoiceService electronicInvoices;
    private final InvoiceStockOutbox stockOutbox;
    private final SaleRecordedOutbox saleOutbox;
    private final MoneyAccountService accounts;
    private final CashSessionService cash;
    private final Clock clock;

    public CreditNoteService(CreditNoteRepository repository, InvoiceRepository invoices, CreditNoteNumberSequence numbers,
            NcfSequence ncfs, ElectronicInvoiceRepository electronicRepository, ElectronicInvoiceService electronicInvoices,
            InvoiceStockOutbox stockOutbox, SaleRecordedOutbox saleOutbox, MoneyAccountService accounts,
            CashSessionService cash, Clock clock) {
        this.repository = repository;
        this.invoices = invoices;
        this.numbers = numbers;
        this.ncfs = ncfs;
        this.electronicRepository = electronicRepository;
        this.electronicInvoices = electronicInvoices;
        this.stockOutbox = stockOutbox;
        this.saleOutbox = saleOutbox;
        this.accounts = accounts;
        this.cash = cash;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<CreditNote> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(CreditNoteService::loaded);
    }

    /** Those of an invoice, from first to last. */
    @Transactional(readOnly = true)
    public List<CreditNote> list(long companyId, UUID invoiceId) {
        invoices.findByCompanyIdAndId(companyId, invoiceId).filter(i -> !i.isOpeningBalance()).orElseThrow(CreditNoteService::invoiceNotFound);
        return repository.findByCompanyIdAndInvoiceIdOrderByNumberAsc(companyId, invoiceId).stream()
            .map(CreditNoteService::loaded).toList();
    }

    /**
     * Issues the note with the invoice locked: two notes, or a note and a collection, at the same time are serialized and the
     * second one sees the new balance and version. More than 30 days after the invoice it does not return the ITBIS: on a
     * credit one credited in full, the customer still owes it.
     */
    @Transactional
    public CreditNote create(CreateCreditNoteCommand command, InvoiceIssuer issuer, UUID actorId, String actorName,
            LocalDate today) {
        var existing = findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        var session = cash.openForCash(command.companyId(), actorId, command.refund().method());
        var invoice = invoices.findByCompanyIdAndIdForUpdate(command.companyId(), command.invoiceId())
            .filter(i -> !i.isOpeningBalance()).orElseThrow(CreditNoteService::invoiceNotFound);
        if (invoice.getStatus() != InvoiceStatus.ISSUED) throw invalid(DRAFT);
        if (invoice.getVersion() != command.invoiceVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        var sent = electronicRepository.findById(invoice.getId());
        if (sent.isPresent() && !sent.get().getStatus().isAccepted()) throw invalid(NOT_ACCEPTED);

        boolean withoutItbis = TaxRules.creditNoteExcludesItbis(invoice.getIssueDate(), today);
        var previous = repository.findByCompanyIdAndInvoiceIdOrderByNumberAsc(command.companyId(), invoice.getId());
        var lines = lines(command, invoice, previous, withoutItbis);
        boolean products = lines.stream().anyMatch(l -> l.getCredited().getProductType() == ProductType.PRODUCT);
        var values = command.restock() && !products ? withoutRestock(command) : command;
        var before = previous.stream().map(CreditNote::getNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        var note = CreditNote.create(values, invoice, lines, issuer, today, withoutItbis, before, actorId, actorName);
        if (note.getTotal().signum() == 0) throw invalid(NO_AMOUNT);

        BigDecimal refund = invoice.applyCredit(note.getTotal());
        requireRefundData(command, refund);
        if (refund.signum() > 0) {
            accounts.requireActive(command.companyId(), command.refund().accountId(), "refundAccount");
            note.refund(refund, command.refund());
            session.ifPresent(s -> {
                s.registerCashRefund(refund);
                note.refundedFrom(s);
            });
        }
        // An electronic invoice is only corrected with another electronic receipt.
        boolean electronic = issuer.electronic() || sent.isPresent();
        note.number(numbers.next(command.companyId()), ncfs.nextCreditNote(command.companyId(), electronic, today));
        CreditNote saved;
        try {
            saved = repository.saveAndFlush(note);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        invoices.saveAndFlush(invoice);
        stockOutbox.returned(saved, invoice.getWarehouseId());
        saleOutbox.credited(saved);
        if (electronic) electronicInvoices.issued(saved, issuer.taxId());
        return loaded(saved);
    }

    /** Resends a rejected note to the DGII, with another e-NCF. It does not repeat its effects. */
    @Transactional
    public CreditNote resend(long companyId, UUID creditNoteId, LocalDate today) {
        var note = repository.findForUpdate(companyId, creditNoteId).orElseThrow(CreditNoteService::notFound);
        var electronic = electronicRepository.findForUpdate(creditNoteId)
            .filter(e -> e.getStatus() == ElectronicStatus.REJECTED)
            .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, NOT_REJECTED));
        String rejected = note.getNcf();
        note.replaceRejectedNcf(ncfs.nextCreditNote(companyId, true, today));
        electronic.resend(rejected, clock.instant());
        return loaded(repository.saveAndFlush(note));
    }

    /** The requested lines, with what is left to credit of each one checked. */
    private List<CreditNoteLine> lines(CreateCreditNoteCommand command, Invoice invoice, List<CreditNote> previous,
            boolean withoutItbis) {
        Map<Integer, BigDecimal> before = new HashMap<>();
        Map<Integer, List<String>> back = new HashMap<>();
        previous.forEach(n -> n.getLines().forEach(l -> {
            before.merge(l.getInvoiceLine(), l.getCredited().getQuantity(), BigDecimal::add);
            back.computeIfAbsent(l.getInvoiceLine(), line -> new ArrayList<>()).addAll(l.getCredited().getSerials());
        }));
        var errors = new ValidationErrors();
        var lines = new ArrayList<CreditNoteLine>();
        for (int i = 0; i < command.lines().size(); i++) {
            var requested = command.lines().get(i);
            int index = requested.invoiceLine();
            if (index < 0 || index >= invoice.getLines().size()) {
                errors.reject("lines[" + i + "].line", UNKNOWN_LINE);
                continue;
            }
            var line = invoice.getLines().get(index);
            var already = before.getOrDefault(index, BigDecimal.ZERO);
            var left = line.getQuantity().subtract(already);
            if (requested.quantity().compareTo(left) > 0) {
                errors.reject("lines[" + i + "].quantity", ONLY_LEFT.formatted(left.stripTrailingZeros().toPlainString()));
                continue;
            }
            var serials = requested.serials();
            if (line.getSerials().isEmpty()) {
                if (!serials.isEmpty()) errors.reject("lines[" + i + "].serials", "serialNotTracked");
            } else {
                var remaining = line.getSerials().stream().filter(s -> !back.getOrDefault(index, List.of()).contains(s)).toList();
                if (serials.isEmpty() && requested.quantity().compareTo(left) == 0) serials = remaining;
                SerialNumbers.requireOnePerUnit(requested.quantity(), serials, "lines[" + i + "].", errors);
                SerialNumbers.requireIn(remaining, serials, "lines[" + i + "].", errors);
            }
            lines.add(new CreditNoteLine(index, line, already, requested.quantity(), serials, withoutItbis));
        }
        if (errors.hasErrors()) throw invalid(errors.details());
        return lines;
    }

    private static void requireRefundData(CreateCreditNoteCommand command, BigDecimal refund) {
        var payment = command.refund();
        var errors = new ValidationErrors();
        if (refund.signum() > 0) {
            if (payment.method() == null) errors.reject("refundMethod", REFUND_REQUIRED);
            if (payment.accountId() == null) errors.reject("refundAccount", REFUND_REQUIRED);
        } else {
            if (payment.method() != null) errors.reject("refundMethod", NO_REFUND);
            if (payment.accountId() != null) errors.reject("refundAccount", NO_REFUND);
            if (payment.reference() != null) errors.reject("refundReference", NO_REFUND);
        }
        if (errors.hasErrors()) throw invalid(errors.details());
    }

    /** Services only: there is nothing to return to inventory. */
    private static CreateCreditNoteCommand withoutRestock(CreateCreditNoteCommand c) {
        return new CreateCreditNoteCommand(c.companyId(), c.invoiceId(), c.invoiceVersion(), c.reason(), false, c.lines(),
            c.refund(), c.idempotencyKey());
    }

    private static CreditNote loaded(CreditNote note) {
        note.getLines().size();
        return note;
    }

    private static ServiceException invalid(String details) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, details);
    }

    private static ServiceException invoiceNotFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, InvoiceService.NOT_FOUND);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
