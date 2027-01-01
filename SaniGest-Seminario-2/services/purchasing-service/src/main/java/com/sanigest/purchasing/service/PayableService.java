package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.command.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.page.PayablePage;
import com.sanigest.purchasing.dtos.page.SupplierAgingPage;
import com.sanigest.purchasing.dtos.query.PayableQuery;
import com.sanigest.purchasing.dtos.result.SupplierPaymentResult;
import com.sanigest.purchasing.dtos.view.PayableDetail;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.exceptions.PayableErrors;
import com.sanigest.purchasing.mappers.AuditSnapshotMapper;
import com.sanigest.purchasing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.purchasing.messaging.outbox.SupplierPaymentOutbox;
import com.sanigest.purchasing.policy.SupplierPaymentPolicy;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
import com.sanigest.purchasing.repository.query.PayableTotalsQuery;
import com.sanigest.purchasing.repository.sequence.SupplierPaymentNumberSequence;
import com.sanigest.purchasing.utils.facade.PayableFacade;
import com.sanigest.purchasing.utils.specification.PayableSpecifications;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence of accounts payable and supplier payments. Without remote calls: {@link PayableFacade} resolves identity
 * and authorization before opening the transaction. The payment, its receipt number and the document's new balance are
 * written together, with its event for "Ingresos y egresos" ({@link SupplierPaymentOutbox}): if something fails,
 * nothing is left half done. Purchasing is the sole owner of {@code balance} and
 * {@code paymentStatus}.
 */
@Service
public class PayableService {

    private final PurchaseRepository purchases;
    private final SupplierPaymentRepository payments;
    private final SupplierPaymentNumberSequence numbers;
    private final PayableTotalsQuery totals;
    private final SupplierPaymentOutbox outbox;
    private final WithholdingService withholdings;
    private final DocumentAuditOutbox auditOutbox;

    public PayableService(PurchaseRepository purchases, SupplierPaymentRepository payments,
            SupplierPaymentNumberSequence numbers, PayableTotalsQuery totals, SupplierPaymentOutbox outbox,
            WithholdingService withholdings, DocumentAuditOutbox auditOutbox) {
        this.purchases = purchases;
        this.payments = payments;
        this.numbers = numbers;
        this.totals = totals;
        this.outbox = outbox;
        this.withholdings = withholdings;
        this.auditOutbox = auditOutbox;
    }

    /** Page already converted within the transaction, plus the totals of the full filter. Stable order. */
    @Transactional(readOnly = true)
    public <T> PayablePage<T> list(PayableQuery query, Function<Purchase, T> mapper) {
        Sort sort = switch (query.sort()) {
            case DUE_DATE_ASC -> Sort.by(Sort.Order.asc("dueDate"), Sort.Order.asc("number"), Sort.Order.asc("id"));
            case DUE_DATE_DESC -> Sort.by(Sort.Order.desc("dueDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
            case BALANCE_DESC -> Sort.by(Sort.Order.desc("balance"), Sort.Order.asc("dueDate"), Sort.Order.asc("id"));
        };
        var page = purchases.findAll(PayableSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return new PayablePage<>(PageResult.of(page, mapper), totals.calculateTotals(query));
    }

    /** Aging of balances per supplier: the page and the total of all of them. */
    @Transactional(readOnly = true)
    public SupplierAgingPage bySupplier(PayableQuery query) {
        return new SupplierAgingPage(totals.bySupplier(query), totals.calculateBalances(query), query.today());
    }

    @Transactional(readOnly = true)
    public PayableDetail get(long companyId, UUID purchaseId, LocalDate today) {
        var purchase = requirePayable(purchases.findByCompanyIdAndId(companyId, purchaseId));
        return new PayableDetail(purchase,
            payments.findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(companyId, purchaseId), today,
            withholdings.calculateWithholdable(purchase));
    }

    @Transactional(readOnly = true)
    public Optional<SupplierPaymentResult> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return payments.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(supplierPayment -> toPaymentResult(supplierPayment,
                purchases.findByCompanyIdAndId(companyId, supplierPayment.getPurchaseId()).orElseThrow()));
    }

    /**
     * Records the payment with the document locked ({@code FOR UPDATE}): two simultaneous payments are serialized and
     * the second one sees the new balance and version. Order of the checks: the payable exists; the user can read its
     * type ({@code visibleTypes}); then the conflict (paid or old version, 409), because with an already paid document
     * the reason is not the amount; then balance and dates (400).
     */
    @Transactional
    public SupplierPaymentResult register(RegisterSupplierPaymentCommand command, Set<PurchaseType> visibleTypes,
            UUID actorId, String actorName, LocalDate today) {
        var existing = payments.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return toPaymentResult(existing.get(),
                purchases.findByCompanyIdAndId(command.companyId(), existing.get().getPurchaseId()).orElseThrow());
        }
        var purchase = requirePayable(purchases.findByCompanyIdAndIdForUpdate(command.companyId(),
            command.purchaseId()));
        if (!visibleTypes.contains(purchase.getType())) {
            throw PayableErrors.denied();
        }
        if (purchase.getBalance().signum() == 0) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, PayableErrors.ALREADY_PAID);
        }
        if (purchase.getVersion() != command.purchaseVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, PayableErrors.VERSION_CONFLICT);
        }
        var errors = new ValidationErrors();
        if (command.amount().compareTo(purchase.getBalance()) > 0) {
            errors.reject("amount", SupplierPaymentPolicy.AMOUNT_OVER_BALANCE);
        }
        if (command.paymentDate().isBefore(purchase.getDocumentDate())) {
            errors.reject("paymentDate", SupplierPaymentPolicy.DATE_BEFORE_DOCUMENT);
        } else if (command.paymentDate().isAfter(today)) {
            errors.reject("paymentDate", SupplierPaymentPolicy.DATE_IN_FUTURE);
        }
        var withholding = withholdings.createWithholding(command.withholding(), purchase, command.paymentDate(),
            errors);
        if (withholding.getTotal().compareTo(command.amount()) >= 0) {
            errors.reject("amount", SupplierPaymentPolicy.WITHHELD_OVER_AMOUNT);
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }

        var payment = SupplierPayment.create(purchase, numbers.next(command.companyId()), command.amount(),
            command.paymentDate(), command.method(), command.accountId(), command.reference(), command.notes(),
            command.idempotencyKey(), actorId, actorName, withholding);
        var before = AuditSnapshotMapper.ofBalance(purchase);
        purchase.applyPayment(command.amount(), withholding);
        SupplierPaymentResult result;
        try {
            // The saved instance is the one that carries createdAt.
            result = toPaymentResult(payments.saveAndFlush(payment), purchases.saveAndFlush(purchase));
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        outbox.appendPayment(result.payment(), purchase);
        auditOutbox.appendPaid(before, purchase, result.payment(), actorId);
        return result;
    }

    private SupplierPaymentResult toPaymentResult(SupplierPayment payment, Purchase purchase) {
        return new SupplierPaymentResult(payment, purchase, withholdings.calculateWithholdable(purchase));
    }

    /** Only a document on credit is a payable; any other responds as nonexistent. */
    private static Purchase requirePayable(Optional<Purchase> purchase) {
        return purchase.filter(Purchase::isPayable).orElseThrow(PayableErrors::notFound);
    }
}
