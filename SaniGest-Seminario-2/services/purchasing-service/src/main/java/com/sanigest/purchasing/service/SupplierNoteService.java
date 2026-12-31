package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.PurchaseReceptions;
import com.sanigest.purchasing.dtos.RegisterSupplierNoteCommand;
import com.sanigest.purchasing.dtos.SupplierNotes;
import com.sanigest.purchasing.dtos.SupplierNotes.Returnable;
import com.sanigest.purchasing.entity.AddedTaxes;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.PurchaseReceptionLine;
import com.sanigest.purchasing.entity.SupplierNote;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.SupplierNoteKind;
import com.sanigest.purchasing.messaging.PurchaseRecordedOutbox;
import com.sanigest.purchasing.messaging.PurchaseStockOutbox;
import com.sanigest.purchasing.messaging.SupplierPaymentOutbox;
import com.sanigest.purchasing.policy.SupplierNotePolicy;
import com.sanigest.purchasing.policy.SupplierPaymentPolicy;
import com.sanigest.purchasing.repository.PurchaseReceptionRepository;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierNoteNumberSequence;
import com.sanigest.purchasing.repository.SupplierNoteRepository;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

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

    static final String VERSION_CONFLICT = "The operation changed";
    static final String DRAFT = "purchaseId: supplierNoteDraft";
    static final String WITHOUT_NCF = "purchaseId: supplierNoteWithoutNcf";
    static final String DUPLICATE_NCF = "ncfRepeatedInNote(number=%s)";
    static final String OVER_TOTAL = "supplierNoteOverTotal(amount=%s)";
    static final String OVER_ITBIS = "supplierNoteOverItbis(amount=%s)";
    static final String OVER_TAX = "supplierNoteOverTax(amount=%s)";
    static final String MONEY_REQUIRED = "requiredNoteMovesMoney";
    static final String NO_MONEY = "supplierNoteNoMoney";
    static final String NOT_RECEIVED = "supplierNoteNotReceived";
    static final String OVER_RECEIVED = "supplierNoteOverReceived(quantity=%s)";

    private final SupplierNoteRepository repository;
    private final PurchaseRepository purchases;
    private final PurchaseReceptionRepository receptions;
    private final SupplierNoteNumberSequence numbers;
    private final PurchaseStockOutbox stockOutbox;
    private final PurchaseRecordedOutbox recordedOutbox;
    private final SupplierPaymentOutbox paymentOutbox;

    public SupplierNoteService(SupplierNoteRepository repository, PurchaseRepository purchases,
            PurchaseReceptionRepository receptions, SupplierNoteNumberSequence numbers, PurchaseStockOutbox stockOutbox,
            PurchaseRecordedOutbox recordedOutbox, SupplierPaymentOutbox paymentOutbox) {
        this.repository = repository;
        this.purchases = purchases;
        this.receptions = receptions;
        this.numbers = numbers;
        this.stockOutbox = stockOutbox;
        this.recordedOutbox = recordedOutbox;
        this.paymentOutbox = paymentOutbox;
    }

    @Transactional(readOnly = true)
    public SupplierNotes list(long companyId, UUID purchaseId) {
        var purchase = purchases.findByCompanyIdAndId(companyId, purchaseId).filter(p -> !p.isOpeningBalance())
            .orElseThrow(SupplierNoteService::notFound);
        var notes = notesOf(purchase);
        return new SupplierNotes(purchase.getId(), purchase.getVersion(), notes, returnable(purchase, notes));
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
            .filter(p -> !p.isOpeningBalance()).orElseThrow(SupplierNoteService::notFound);
        if (purchase.getStatus() != PurchaseStatus.REGISTERED) throw invalid(DRAFT);
        if (purchase.getNcf() == null) throw invalid(WITHOUT_NCF);
        if (purchase.getVersion() != command.purchaseVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        var previous = notesOf(purchase);
        var errors = new ValidationErrors();
        checkDocument(command, purchase, previous, today, errors);
        var returned = returned(command, returnable(purchase, previous), errors);
        if (errors.hasErrors()) throw invalid(errors.details());

        BigDecimal settled = purchase.applyNote(command.kind(), command.total());
        checkSettlement(command, settled, errors);
        if (errors.hasErrors()) throw invalid(errors.details());

        var note = SupplierNote.create(command, purchase, numbers.next(command.companyId()), settled, returned, actorId,
            actorName);
        SupplierNote saved;
        try {
            saved = repository.saveAndFlush(note);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        purchases.saveAndFlush(purchase);
        if (!returned.isEmpty()) stockOutbox.returned(purchase, saved, command.allowNegativeStock());
        if (settled.signum() > 0) paymentOutbox.settled(saved, purchase);
        recordedOutbox.noted(saved, purchase, SupplierNotePolicy.itbisLeft(purchase, previous));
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
            .ifPresent(other -> errors.reject("ncf", DUPLICATE_NCF.formatted(other.getNumber())));
        if (command.kind() == SupplierNoteKind.DEBIT) return;
        BigDecimal itbisLeft = SupplierNotePolicy.itbisLeft(purchase, previous);
        if (command.total().compareTo(purchase.getNetTotal()) > 0) {
            errors.reject(command.goodsAmount().signum() > 0 ? "goodsAmount" : "servicesAmount",
                OVER_TOTAL.formatted(purchase.getNetTotal().toPlainString()));
            return;
        }
        if (command.itbis().compareTo(itbisLeft) > 0) {
            errors.reject("itbis", OVER_ITBIS.formatted(itbisLeft.toPlainString()));
        }
        var left = previous.stream()
            .map(n -> n.getKind() == SupplierNoteKind.DEBIT ? n.getTaxes() : n.getTaxes().negate())
            .reduce(purchase.getTaxes().addedTaxes(), AddedTaxes::plus);
        checkTax("selectiveTax", command.taxes().selectiveTax(), left.selectiveTax(), errors);
        checkTax("otherTaxes", command.taxes().otherTaxes(), left.otherTaxes(), errors);
        checkTax("legalTip", command.taxes().legalTip(), left.legalTip(), errors);
    }

    private static void checkTax(String field, BigDecimal amount, BigDecimal left, ValidationErrors errors) {
        if (amount.compareTo(left) > 0) errors.reject("taxes." + field, OVER_TAX.formatted(left.toPlainString()));
    }

    /** With money involved it must be said how it moved; without it, it is not accepted. */
    private static void checkSettlement(RegisterSupplierNoteCommand command, BigDecimal settled, ValidationErrors errors) {
        var payment = command.settlement();
        if (settled.signum() > 0) {
            if (payment.method() == null) errors.reject("paymentMethod", MONEY_REQUIRED);
            if (payment.accountId() == null) errors.reject("paymentAccount", MONEY_REQUIRED);
        } else {
            if (payment.method() != null) errors.reject("paymentMethod", NO_MONEY);
            if (payment.accountId() != null) errors.reject("paymentAccount", NO_MONEY);
            if (payment.reference() != null) errors.reject("paymentReference", NO_MONEY);
        }
    }

    private static List<PurchaseReceptionLine> returned(RegisterSupplierNoteCommand command, List<Returnable> returnable,
            ValidationErrors errors) {
        var products = returnable.stream().collect(Collectors.toMap(Returnable::productId, Function.identity()));
        var lines = new ArrayList<PurchaseReceptionLine>();
        for (int i = 0; i < command.returned().size(); i++) {
            var line = command.returned().get(i);
            var product = products.get(line.productId());
            if (product == null) {
                errors.reject("returned[" + i + "].productId", NOT_RECEIVED);
            } else if (line.quantity().compareTo(product.quantity()) > 0) {
                errors.reject("returned[" + i + "].quantity",
                    OVER_RECEIVED.formatted(product.quantity().stripTrailingZeros().toPlainString()));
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
    private List<Returnable> returnable(Purchase purchase, List<SupplierNote> notes) {
        if (!purchase.isReceivable()) return List.of();
        Map<UUID, BigDecimal> returned = new HashMap<>();
        Map<UUID, List<String>> serials = new HashMap<>();
        var received = receptions.findByCompanyIdAndPurchaseIdOrderByNumberAsc(purchase.getCompanyId(), purchase.getId());
        received.forEach(r -> r.getLines().forEach(l ->
            serials.computeIfAbsent(l.getProductId(), id -> new ArrayList<>()).addAll(l.getSerials())));
        notes.forEach(n -> n.getReturned().forEach(l -> {
            returned.merge(l.getProductId(), l.getQuantity(), BigDecimal::add);
            // Only once: the supplier may have sent it again in another reception.
            l.getSerials().forEach(serials.getOrDefault(l.getProductId(), new ArrayList<>())::remove);
        }));
        return PurchaseReceptions.of(purchase, received).products().stream()
            .map(p -> new Returnable(p.productId(), p.productName(),
                p.received().subtract(returned.getOrDefault(p.productId(), BigDecimal.ZERO)),
                List.copyOf(serials.getOrDefault(p.productId(), List.of()))))
            .filter(p -> p.quantity().signum() > 0)
            .toList();
    }

    private List<SupplierNote> notesOf(Purchase purchase) {
        return repository.findByCompanyIdAndPurchaseIdOrderByNumberAsc(purchase.getCompanyId(), purchase.getId());
    }

    private static ServiceException invalid(String details) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, details);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, PurchaseService.NOT_FOUND);
    }
}
