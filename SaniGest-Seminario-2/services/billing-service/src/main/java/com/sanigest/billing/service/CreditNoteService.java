package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.CreateCreditNoteCommand;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.entity.CreditNote;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.embeddable.CreditNoteLine;
import com.sanigest.billing.enums.status.ElectronicStatus;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.exceptions.CreditNoteErrors;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.billing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.billing.messaging.outbox.InvoiceStockOutbox;
import com.sanigest.billing.messaging.outbox.SaleRecordedOutbox;
import com.sanigest.billing.policy.TaxRules;
import com.sanigest.billing.repository.CreditNoteRepository;
import com.sanigest.billing.repository.ElectronicInvoiceRepository;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.sequence.CreditNoteNumberSequence;
import com.sanigest.billing.repository.sequence.NcfSequence;
import com.sanigest.billing.utils.facade.CreditNoteFacade;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;
import com.sanigest.validation.format.UnitQuantity;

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

    private final CreditNoteRepository repository;
    private final InvoiceRepository invoices;
    private final CreditNoteNumberSequence numbers;
    private final NcfSequence ncfs;
    private final ElectronicInvoiceRepository electronicRepository;
    private final ElectronicInvoiceService electronicInvoices;
    private final InvoiceStockOutbox stockOutbox;
    private final SaleRecordedOutbox saleOutbox;
    private final DocumentAuditOutbox auditOutbox;
    private final MoneyAccountService accounts;
    private final CashSessionService cash;
    private final Clock clock;

    public CreditNoteService(CreditNoteRepository repository, InvoiceRepository invoices, CreditNoteNumberSequence numbers,
            NcfSequence ncfs, ElectronicInvoiceRepository electronicRepository, ElectronicInvoiceService electronicInvoices,
            InvoiceStockOutbox stockOutbox, SaleRecordedOutbox saleOutbox, DocumentAuditOutbox auditOutbox,
            MoneyAccountService accounts, CashSessionService cash, Clock clock) {
        this.repository = repository;
        this.invoices = invoices;
        this.numbers = numbers;
        this.ncfs = ncfs;
        this.electronicRepository = electronicRepository;
        this.electronicInvoices = electronicInvoices;
        this.stockOutbox = stockOutbox;
        this.saleOutbox = saleOutbox;
        this.auditOutbox = auditOutbox;
        this.accounts = accounts;
        this.cash = cash;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<CreditNote> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(CreditNoteService::withLinesLoaded);
    }

    /** Those of an invoice, from first to last. */
    @Transactional(readOnly = true)
    public List<CreditNote> list(long companyId, UUID invoiceId) {
        invoices.findByCompanyIdAndId(companyId, invoiceId).filter(candidate -> !candidate.isOpeningBalance())
            .orElseThrow(CreditNoteErrors::invoiceNotFound);
        return repository.findByCompanyIdAndInvoiceIdOrderByNumberAsc(companyId, invoiceId).stream()
            .map(CreditNoteService::withLinesLoaded).toList();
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
            .filter(candidate -> !candidate.isOpeningBalance()).orElseThrow(CreditNoteErrors::invoiceNotFound);
        if (invoice.getStatus() != InvoiceStatus.ISSUED) throw invalidArgument(CreditNoteErrors.DRAFT);
        if (invoice.getVersion() != command.invoiceVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CreditNoteErrors.VERSION_CONFLICT);
        }
        var sent = electronicRepository.findById(invoice.getId());
        if (sent.isPresent() && !sent.get().getStatus()
            .isAccepted()) throw invalidArgument(CreditNoteErrors.NOT_ACCEPTED);

        boolean withoutItbis = TaxRules.creditNoteExcludesItbis(invoice.getIssueDate(), today);
        var previous = repository.findByCompanyIdAndInvoiceIdOrderByNumberAsc(command.companyId(), invoice.getId());
        var lines = buildLines(command, invoice, previous, withoutItbis);
        boolean products = lines.stream()
            .anyMatch(creditNoteLine -> creditNoteLine.getCredited().getProductType() == ProductType.PRODUCT);
        var values = command.restock() && !products ? withoutRestock(command) : command;
        var before = previous.stream().map(CreditNote::getNet).reduce(BigDecimal.ZERO, BigDecimal::add);
        var note = CreditNote.create(values, invoice, lines, issuer, today, withoutItbis, before, actorId, actorName);
        if (note.getTotal().signum() == 0) throw invalidArgument(CreditNoteErrors.NO_AMOUNT);

        var invoiceBefore = AuditSnapshotMapper.ofBalance(invoice);
        BigDecimal balanceBefore = invoice.getBalance();
        BigDecimal refund = invoice.applyCredit(note.getTotal());
        requireRefundData(command, refund);
        if (refund.signum() > 0) {
            accounts.requireActive(command.companyId(), command.refund().accountId(), "refundAccount");
            note.refund(refund, command.refund());
            session.ifPresent(serial -> {
                serial.registerCashRefund(refund);
                note.refundedFrom(serial);
            });
        }
        // An electronic invoice is only corrected with another electronic receipt.
        boolean electronic = issuer.electronic() || sent.isPresent();
        note.assignNumber(numbers.next(command.companyId()),
            ncfs.nextCreditNote(command.companyId(), electronic, today));
        CreditNote saved;
        try {
            saved = repository.saveAndFlush(note);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        invoices.saveAndFlush(invoice);
        stockOutbox.appendReturn(saved, invoice.getWarehouseId());
        saleOutbox.appendCredit(saved, balanceBefore.subtract(invoice.getBalance()));
        auditOutbox.appendCredited(invoiceBefore, invoice, saved, actorId);
        if (electronic) electronicInvoices.registerIssued(saved, issuer.taxId());
        return withLinesLoaded(saved);
    }

    /** Resends a rejected note to the DGII, with another e-NCF. It does not repeat its effects. */
    @Transactional
    public CreditNote resend(long companyId, UUID creditNoteId, LocalDate today, UUID actorId) {
        var note = repository.findForUpdate(companyId, creditNoteId).orElseThrow(CreditNoteErrors::notFound);
        var electronic = electronicRepository.findForUpdate(creditNoteId)
            .filter(electronicInvoice -> electronicInvoice.getStatus() == ElectronicStatus.REJECTED)
            .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, CreditNoteErrors.NOT_REJECTED));
        var before = AuditSnapshotMapper.of(note);
        String rejected = note.getNcf();
        note.replaceRejectedNcf(ncfs.nextCreditNote(companyId, true, today));
        electronic.resend(rejected, clock.instant());
        var saved = repository.saveAndFlush(note);
        auditOutbox.appendIssued(before, saved, actorId);
        return withLinesLoaded(saved);
    }

    /** The requested lines, with what is left to credit of each one checked. */
    private List<CreditNoteLine> buildLines(CreateCreditNoteCommand command, Invoice invoice, List<CreditNote> previous,
            boolean withoutItbis) {
        Map<Integer, BigDecimal> before = new HashMap<>();
        Map<Integer, List<String>> back = new HashMap<>();
        previous.forEach(creditNote -> creditNote.getLines().forEach(creditNoteLine -> {
            before.merge(creditNoteLine.getInvoiceLine(), creditNoteLine.getCredited().getQuantity(), BigDecimal::add);
            back.computeIfAbsent(creditNoteLine.getInvoiceLine(), line -> new ArrayList<>())
                .addAll(creditNoteLine.getCredited().getSerials());
        }));
        var errors = new ValidationErrors();
        var lines = new ArrayList<CreditNoteLine>();
        for (int i = 0; i < command.lines().size(); i++) {
            var requested = command.lines().get(i);
            int index = requested.invoiceLine();
            if (index < 0 || index >= invoice.getLines().size()) {
                errors.reject("lines[" + i + "].line", CreditNoteErrors.UNKNOWN_LINE);
                continue;
            }
            var line = invoice.getLines().get(index);
            var already = before.getOrDefault(index, BigDecimal.ZERO);
            var left = line.getQuantity().subtract(already);
            if (requested.quantity().compareTo(left) > 0) {
                errors.reject("lines[" + i + "].quantity", CreditNoteErrors.ONLY_LEFT.formatted(left.stripTrailingZeros().toPlainString()));
                continue;
            }
            var serials = requested.serials();
            if (line.getSerials().isEmpty()) {
                if (!serials.isEmpty()) errors.reject("lines[" + i + "].serials", "serialNotTracked");
            } else {
                var remaining = line.getSerials().stream()
                    .filter(serial -> !back.getOrDefault(index, List.of()).contains(serial)).toList();
                if (serials.isEmpty() && requested.quantity().compareTo(left) == 0) serials = remaining;
                SerialNumbers.requireOnePerUnit(UnitQuantity.toOwnUnit(requested.quantity(), line.getUnitFactor()), serials, "lines[" + i + "].", errors);
                SerialNumbers.requireIn(remaining, serials, "lines[" + i + "].", errors);
            }
            lines.add(new CreditNoteLine(index, line, already, requested.quantity(), serials, withoutItbis));
        }
        if (errors.hasErrors()) throw invalidArgument(errors.details());
        return lines;
    }

    private static void requireRefundData(CreateCreditNoteCommand command, BigDecimal refund) {
        var payment = command.refund();
        var errors = new ValidationErrors();
        if (refund.signum() > 0) {
            if (payment.method() == null) errors.reject("refundMethod", CreditNoteErrors.REFUND_REQUIRED);
            if (payment.accountId() == null) errors.reject("refundAccount", CreditNoteErrors.REFUND_REQUIRED);
        } else {
            if (payment.method() != null) errors.reject("refundMethod", CreditNoteErrors.NO_REFUND);
            if (payment.accountId() != null) errors.reject("refundAccount", CreditNoteErrors.NO_REFUND);
            if (payment.reference() != null) errors.reject("refundReference", CreditNoteErrors.NO_REFUND);
        }
        if (errors.hasErrors()) throw invalidArgument(errors.details());
    }

    /** Services only: there is nothing to return to inventory. */
    private static CreateCreditNoteCommand withoutRestock(CreateCreditNoteCommand command) {
        return new CreateCreditNoteCommand(command.companyId(), command.invoiceId(), command.invoiceVersion(),
            command.reason(), false, command.lines(),
            command.refund(), command.idempotencyKey());
    }

    private static CreditNote withLinesLoaded(CreditNote note) {
        note.getLines().size();
        return note;
    }

    private static ServiceException invalidArgument(String details) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, details);
    }
}
