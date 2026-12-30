package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.PayableDetail;
import com.sanigest.purchasing.dtos.PayablePage;
import com.sanigest.purchasing.dtos.PayableQuery;
import com.sanigest.purchasing.dtos.RegisterSupplierPaymentCommand;
import com.sanigest.purchasing.dtos.SupplierAgingPage;
import com.sanigest.purchasing.dtos.SupplierPaymentResult;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.entity.SupplierPayment;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.messaging.SupplierPaymentOutbox;
import com.sanigest.purchasing.policy.SupplierPaymentPolicy;
import com.sanigest.purchasing.repository.PayableSpecifications;
import com.sanigest.purchasing.repository.PayableTotalsQuery;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierPaymentNumberSequence;
import com.sanigest.purchasing.repository.SupplierPaymentRepository;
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

    /** Same message if it does not exist, if it belongs to another company, if it is a draft or cash, or if the id is not a UUID. */
    public static final String NOT_FOUND = "La cuenta por pagar no existe en la empresa";
    static final String ALREADY_PAID = "La compra ya está pagada";
    static final String VERSION_CONFLICT = "La compra cambió; revisa el saldo antes de registrar el pago";

    private final PurchaseRepository purchases;
    private final SupplierPaymentRepository payments;
    private final SupplierPaymentNumberSequence numbers;
    private final PayableTotalsQuery totals;
    private final SupplierPaymentOutbox outbox;
    private final WithholdingService withholdings;

    public PayableService(PurchaseRepository purchases, SupplierPaymentRepository payments,
            SupplierPaymentNumberSequence numbers, PayableTotalsQuery totals, SupplierPaymentOutbox outbox,
            WithholdingService withholdings) {
        this.purchases = purchases;
        this.payments = payments;
        this.numbers = numbers;
        this.totals = totals;
        this.outbox = outbox;
        this.withholdings = withholdings;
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
        return new PayablePage<>(PageResult.of(page, mapper), totals.totals(query));
    }

    /** Aging of balances per supplier: the page and the total of all of them. */
    @Transactional(readOnly = true)
    public SupplierAgingPage bySupplier(PayableQuery query) {
        return new SupplierAgingPage(totals.bySupplier(query), totals.balances(query), query.today());
    }

    @Transactional(readOnly = true)
    public PayableDetail get(long companyId, UUID purchaseId, LocalDate today) {
        var purchase = payable(purchases.findByCompanyIdAndId(companyId, purchaseId));
        return new PayableDetail(purchase,
            payments.findByCompanyIdAndPurchaseIdOrderByPaymentDateAscNumberAsc(companyId, purchaseId), today,
            withholdings.withholdable(purchase));
    }

    @Transactional(readOnly = true)
    public Optional<SupplierPaymentResult> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return payments.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(p -> result(p,
                purchases.findByCompanyIdAndId(companyId, p.getPurchaseId()).orElseThrow()));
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
            return result(existing.get(),
                purchases.findByCompanyIdAndId(command.companyId(), existing.get().getPurchaseId()).orElseThrow());
        }
        var purchase = payable(purchases.findByCompanyIdAndIdForUpdate(command.companyId(), command.purchaseId()));
        if (!visibleTypes.contains(purchase.getType())) {
            throw PayableFacade.denied();
        }
        if (purchase.getBalance().signum() == 0) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_PAID);
        }
        if (purchase.getVersion() != command.purchaseVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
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
        var withholding = withholdings.withhold(command.withholding(), purchase, command.paymentDate(), errors);
        if (withholding.getTotal().compareTo(command.amount()) >= 0) {
            errors.reject("amount", SupplierPaymentPolicy.WITHHELD_OVER_AMOUNT);
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }

        var payment = SupplierPayment.create(purchase, numbers.next(command.companyId()), command.amount(),
            command.paymentDate(), command.method(), command.accountId(), command.reference(), command.notes(),
            command.idempotencyKey(), actorId, actorName, withholding);
        purchase.applyPayment(command.amount(), withholding);
        SupplierPaymentResult result;
        try {
            // The saved instance is the one that carries createdAt.
            result = result(payments.saveAndFlush(payment), purchases.saveAndFlush(purchase));
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        outbox.registered(result.payment(), purchase);
        return result;
    }

    private SupplierPaymentResult result(SupplierPayment payment, Purchase purchase) {
        return new SupplierPaymentResult(payment, purchase, withholdings.withholdable(purchase));
    }

    /** Only a document on credit is a payable; any other responds as nonexistent. */
    private static Purchase payable(Optional<Purchase> purchase) {
        return purchase.filter(Purchase::isPayable).orElseThrow(PayableService::notFound);
    }

    static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
