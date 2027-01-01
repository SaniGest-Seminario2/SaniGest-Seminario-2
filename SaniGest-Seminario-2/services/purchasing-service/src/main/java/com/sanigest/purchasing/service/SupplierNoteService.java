package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.dtos.command.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.view.PurchaseReceptions;
import com.sanigest.purchasing.dtos.view.SupplierNotes;
import com.sanigest.purchasing.dtos.view.SupplierNotes.Returnable;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.entity.embeddable.AddedTaxes;
import com.sanigest.purchasing.entity.embeddable.PurchaseReceptionLine;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.type.SupplierNoteKind;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.exceptions.SupplierNoteErrors;
import com.sanigest.purchasing.mappers.AuditSnapshotMapper;
import com.sanigest.purchasing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.purchasing.messaging.outbox.PurchaseRecordedOutbox;
import com.sanigest.purchasing.messaging.outbox.PurchaseStockOutbox;
import com.sanigest.purchasing.messaging.outbox.SupplierPaymentOutbox;
import com.sanigest.purchasing.policy.SupplierNotePolicy;
import com.sanigest.purchasing.policy.SupplierPaymentPolicy;
import com.sanigest.purchasing.repository.PurchaseReceptionRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.purchasing.repository.sequence.SupplierNoteNumberSequence;
import com.sanigest.purchasing.utils.facade.SupplierNoteFacade;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Suppliers' credit and debit notes. It does not authorize: {@link SupplierNoteFacade} does. The note, the purchase's
 * balance, the money that moves, the returned goods and what changes in the reports (outbox) are saved together or nothing
 * is saved.
 */
@Service
public class SupplierNoteService {

    private final SupplierNoteRepository repository;
    private final PurchaseRepository purchases;
    private final PurchaseReceptionRepository receptions;
    private final SupplierNoteNumberSequence numbers;
    private final PurchaseStockOutbox stockOutbox;
    private final PurchaseRecordedOutbox recordedOutbox;
    private final SupplierPaymentOutbox paymentOutbox;
    private final DocumentAuditOutbox auditOutbox;

    public SupplierNoteService(SupplierNoteRepository repository, PurchaseRepository purchases,
            PurchaseReceptionRepository receptions, SupplierNoteNumberSequence numbers, PurchaseStockOutbox stockOutbox,
            PurchaseRecordedOutbox recordedOutbox, SupplierPaymentOutbox paymentOutbox,
            DocumentAuditOutbox auditOutbox) {
        this.repository = repository;
        this.purchases = purchases;
        this.receptions = receptions;
        this.numbers = numbers;
        this.stockOutbox = stockOutbox;
        this.recordedOutbox = recordedOutbox;
        this.paymentOutbox = paymentOutbox;
        this.auditOutbox = auditOutbox;
    }

    @Transactional(readOnly = true)
    public SupplierNotes list(long companyId, UUID purchaseId) {
        var purchase = purchases.findByCompanyIdAndId(companyId, purchaseId).filter(found -> !found.isOpeningBalance())
            .orElseThrow(SupplierNoteErrors::notFound);
        var notes = notesOf(purchase);
        return new SupplierNotes(purchase.getId(), purchase.getVersion(), notes, findReturnable(purchase, notes));
    }

    @Transactional(readOnly = true)
    public Optional<SupplierNote> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey);
    }

    /**
     * Records the note with the purchase locked ({@code FOR UPDATE}): two simultaneous notes, or a note and a
     * payment, are serialized and the second one sees the new balance and version.
     */
    @Transactional
    public SupplierNote register(RegisterSupplierNoteCommand command, UUID actorId, String actorName, LocalDate today) {
        var existing = findByIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) return existing.get();
        var purchase = purchases.findByCompanyIdAndIdForUpdate(command.companyId(), command.purchaseId())
            .filter(found -> !found.isOpeningBalance()).orElseThrow(SupplierNoteErrors::notFound);
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) throw invalidArgument(SupplierNoteErrors.DRAFT);
        if (purchase.getNcf() == null) throw invalidArgument(SupplierNoteErrors.WITHOUT_NCF);
        if (purchase.getVersion() != command.purchaseVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, SupplierNoteErrors.VERSION_CONFLICT);
        }
        var previous = notesOf(purchase);
        var errors = new ValidationErrors();
        checkDocument(command, purchase, previous, today, errors);
        var returned = buildReturnedLines(command, findReturnable(purchase, previous), errors);
        if (errors.hasErrors()) throw invalidArgument(errors.details());

        var before = AuditSnapshotMapper.ofBalance(purchase);
        BigDecimal settled = purchase.applyNote(command.kind(), command.total());
        checkSettlement(command, settled, errors);
        if (errors.hasErrors()) throw invalidArgument(errors.details());

        var note = SupplierNote.create(command, purchase, numbers.next(command.companyId()), settled, returned, actorId,
            actorName);
        SupplierNote saved;
        try {
            saved = repository.saveAndFlush(note);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        purchases.saveAndFlush(purchase);
        if (!returned.isEmpty()) stockOutbox.appendReturn(purchase, saved, command.allowNegativeStock());
        if (settled.signum() > 0) paymentOutbox.appendSettlement(saved, purchase);
        recordedOutbox.appendNote(saved, purchase, SupplierNotePolicy.itbisLeft(purchase, previous));
        auditOutbox.appendNote(before, purchase, saved, actorId);
        return saved;
    }

    private void checkDocument(RegisterSupplierNoteCommand command, Purchase purchase, List<SupplierNote> previous,
            LocalDate today, ValidationErrors errors) {
        if (command.noteDate().isBefore(purchase.getDocumentDate())) {
            errors.reject("noteDate", SupplierPaymentPolicy.DATE_BEFORE_DOCUMENT);
        } else if (command.noteDate().isAfter(today)) {
            errors.reject("noteDate", SupplierPaymentPolicy.DATE_IN_FUTURE);
        }
        repository.findByCompanyIdAndSupplierIdAndNcf(command.companyId(), purchase.getSupplierId(), command.ncf())
            .ifPresent(other -> errors.reject("ncf", SupplierNoteErrors.DUPLICATE_NCF.formatted(other.getNumber())));
        if (command.kind() == SupplierNoteKind.DEBIT) return;
        BigDecimal itbisLeft = SupplierNotePolicy.itbisLeft(purchase, previous);
        if (command.total().compareTo(purchase.getNetTotal()) > 0) {
            errors.reject(command.goodsAmount().signum() > 0 ? "goodsAmount" : "servicesAmount",
                SupplierNoteErrors.OVER_TOTAL.formatted(purchase.getNetTotal().toPlainString()));
            return;
        }
        if (command.itbis().compareTo(itbisLeft) > 0) {
            errors.reject("itbis", SupplierNoteErrors.OVER_ITBIS.formatted(itbisLeft.toPlainString()));
        }
        var left = previous.stream()
            .map(supplierNote -> supplierNote.getKind() == SupplierNoteKind.DEBIT ? supplierNote.getTaxes()
                : supplierNote.getTaxes().negate())
            .reduce(purchase.getTaxes().addedTaxes(), AddedTaxes::plus);
        checkTax("selectiveTax", command.taxes().selectiveTax(), left.selectiveTax(), errors);
        checkTax("otherTaxes", command.taxes().otherTaxes(), left.otherTaxes(), errors);
        checkTax("legalTip", command.taxes().legalTip(), left.legalTip(), errors);
    }

    private static void checkTax(String field, BigDecimal amount, BigDecimal left, ValidationErrors errors) {
        if (amount.compareTo(left) > 0) errors.reject("taxes." + field, SupplierNoteErrors.OVER_TAX.formatted(left.toPlainString()));
    }

    /** With money involved it must be said how it moved; without it, it is not accepted. */
    private static void checkSettlement(RegisterSupplierNoteCommand command, BigDecimal settled, ValidationErrors errors) {
        var payment = command.settlement();
        if (settled.signum() > 0) {
            if (payment.method() == null) errors.reject("paymentMethod", SupplierNoteErrors.MONEY_REQUIRED);
            if (payment.accountId() == null) errors.reject("paymentAccount", SupplierNoteErrors.MONEY_REQUIRED);
        } else {
            if (payment.method() != null) errors.reject("paymentMethod", SupplierNoteErrors.NO_MONEY);
            if (payment.accountId() != null) errors.reject("paymentAccount", SupplierNoteErrors.NO_MONEY);
            if (payment.reference() != null) errors.reject("paymentReference", SupplierNoteErrors.NO_MONEY);
        }
    }

    private static List<PurchaseReceptionLine> buildReturnedLines(RegisterSupplierNoteCommand command,
        List<Returnable> returnable,
            ValidationErrors errors) {
        var products = returnable.stream().collect(Collectors.toMap(Returnable::productId, Function.identity()));
        var lines = new ArrayList<PurchaseReceptionLine>();
        for (int i = 0; i < command.returned().size(); i++) {
            var line = command.returned().get(i);
            var product = products.get(line.productId());
            if (product == null) {
                errors.reject("returned[" + i + "].productId", SupplierNoteErrors.NOT_RECEIVED);
            } else if (line.quantity().compareTo(product.quantity()) > 0) {
                errors.reject("returned[" + i + "].quantity",
                    SupplierNoteErrors.OVER_RECEIVED.formatted(product.quantity().stripTrailingZeros().toPlainString()));
            } else {
                String path = "returned[" + i + "].";
                if (product.serials().isEmpty()) {
                    if (!line.serials().isEmpty()) errors.reject(path + "serials", "serialNotTracked");
                } else {
                    SerialNumbers.requireOnePerUnit(line.quantity(), line.serials(), path, errors);
                    SerialNumbers.requireIn(product.serials(), line.serials(), path, errors);
                }
                lines.add(new PurchaseReceptionLine(line.productId(), product.productName(), line.quantity()).withSerials(line.serials()));
            }
        }
        return lines;
    }

    /** What was received of each product minus what was already returned. An expense or an asset has no products. */
    private List<Returnable> findReturnable(Purchase purchase, List<SupplierNote> notes) {
        if (!purchase.isReceivable()) return List.of();
        Map<UUID, BigDecimal> returned = new HashMap<>();
        Map<UUID, List<String>> serials = new HashMap<>();
        var received = receptions.findByCompanyIdAndPurchaseIdOrderByNumberAsc(purchase.getCompanyId(), purchase.getId());
        received.forEach(purchaseReception -> purchaseReception.getLines().forEach(purchaseReceptionLine ->
            serials.computeIfAbsent(purchaseReceptionLine.getProductId(), id -> new ArrayList<>())
                .addAll(purchaseReceptionLine.getSerials())));
        notes.forEach(supplierNote -> supplierNote.getReturned().forEach(purchaseReceptionLine -> {
            returned.merge(purchaseReceptionLine.getProductId(), purchaseReceptionLine.getQuantity(), BigDecimal::add);
            // Only once: the supplier may have sent it again in another reception.
            purchaseReceptionLine.getSerials()
                .forEach(serials.getOrDefault(purchaseReceptionLine.getProductId(), new ArrayList<>())::remove);
        }));
        return PurchaseReceptions.of(purchase, received).products().stream()
            .map(found -> new Returnable(found.productId(), found.productName(),
                found.received().subtract(returned.getOrDefault(found.productId(), BigDecimal.ZERO)),
                List.copyOf(serials.getOrDefault(found.productId(), List.of()))))
            .filter(found -> found.quantity().signum() > 0)
            .toList();
    }

    private List<SupplierNote> notesOf(Purchase purchase) {
        return repository.findByCompanyIdAndPurchaseIdOrderByNumberAsc(purchase.getCompanyId(), purchase.getId());
    }

    private static ServiceException invalidArgument(String details) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, details);
    }
}
