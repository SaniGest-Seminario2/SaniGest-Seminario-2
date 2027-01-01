package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.dtos.page.PurchasePage;
import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.sort.PurchaseSort;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.exceptions.PurchaseErrors;
import com.sanigest.purchasing.mappers.AuditSnapshotMapper;
import com.sanigest.purchasing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.purchasing.messaging.outbox.PurchaseRecordedOutbox;
import com.sanigest.purchasing.messaging.outbox.PurchaseStockOutbox;
import com.sanigest.purchasing.messaging.outbox.SupplierPaymentOutbox;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.repository.sequence.PurchaseNumberSequence;
import com.sanigest.purchasing.utils.facade.PurchaseFacade;
import com.sanigest.purchasing.utils.specification.PurchaseSpecifications;
import com.sanigest.validation.ValidationErrors;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistence of purchases, expenses and assets. It makes no remote calls: {@link PurchaseFacade} resolves identity,
 * authorization and the catalog's products before opening the transaction. The supplier is local and is checked here,
 * in the same transaction as the write.
 * <p>
 * The returned entities carry the lines already loaded: they are converted outside the transaction.
 * <p>
 * Registering a purchase with the goods received records in the outbox, in the same transaction, its products' stock
 * coming in ({@link PurchaseStockOutbox}). Registering in cash, in addition, the money out for "Ingresos y egresos"
 * ({@link SupplierPaymentOutbox}).
 */
@Service
public class PurchaseService {

    private final PurchaseRepository repository;
    private final SupplierRepository suppliers;
    private final PurchaseNumberSequence numbers;
    private final PurchaseStockOutbox stockOutbox;
    private final PurchaseRecordedOutbox recordedOutbox;
    private final SupplierPaymentOutbox paymentOutbox;
    private final WithholdingService withholdings;
    private final DocumentAuditOutbox auditOutbox;

    public PurchaseService(PurchaseRepository repository, SupplierRepository suppliers,
            PurchaseNumberSequence numbers, PurchaseStockOutbox stockOutbox,
            PurchaseRecordedOutbox recordedOutbox, SupplierPaymentOutbox paymentOutbox,
            WithholdingService withholdings, DocumentAuditOutbox auditOutbox) {
        this.repository = repository;
        this.suppliers = suppliers;
        this.numbers = numbers;
        this.stockOutbox = stockOutbox;
        this.recordedOutbox = recordedOutbox;
        this.paymentOutbox = paymentOutbox;
        this.withholdings = withholdings;
        this.auditOutbox = auditOutbox;
    }

    /**
     * Idempotent creation. The previous check of the key covers the usual retry; the partial unique index
     * {@code uk_purchases_company_idempotency_key} covers two simultaneous submissions
     * ({@link DuplicateIdempotencyKeyException}).
     *
     * @param products each product of the lines, already checked in the catalog
     */
    @Transactional
    public Purchase create(CreatePurchaseCommand command, Map<UUID, CatalogProduct> products, UUID actorId) {
        var existing = repository.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return withLinesLoaded(existing.get());
        }
        var values = command.values();
        String supplierName = activeSupplierName(values.companyId(), values.supplierId());
        requireNewNcf(values, command.idempotencyKey());
        var purchase = Purchase.create(values, numbers.next(values.companyId()), supplierName, products,
            command.idempotencyKey(), actorId);
        applyWithholding(values, purchase);
        Purchase saved;
        try {
            saved = repository.saveAndFlush(purchase);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        publishRegistered(saved);
        auditOutbox.appendCreated(saved, actorId);
        return withLinesLoaded(saved);
    }

    @Transactional(readOnly = true)
    public Optional<Purchase> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(PurchaseService::withLinesLoaded);
    }

    @Transactional(readOnly = true)
    public Purchase get(long companyId, UUID purchaseId) {
        return withLinesLoaded(repository.findByCompanyIdAndId(companyId, purchaseId)
            .filter(purchase -> !purchase.isOpeningBalance())
            .orElseThrow(PurchaseErrors::notFound));
    }

    /**
     * Locks the row and applies optimistic concurrency with the version the client read. Only drafts are edited: a
     * registered document is immutable. The immediate flush leaves the new version and date in the returned entity.
     */
    @Transactional
    public Purchase update(UpdatePurchaseCommand command, Map<UUID, CatalogProduct> products, UUID actorId) {
        var purchase = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.purchaseId())
            .orElseThrow(PurchaseErrors::notFound);
        if (purchase.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, PurchaseErrors.VERSION_CONFLICT);
        }
        if (purchase.getStatus() != PurchaseStatus.DRAFT) {
            throw PurchaseErrors.alreadyRegistered();
        }
        var values = command.values();
        requireNewNcf(values, null);
        var before = AuditSnapshotMapper.of(purchase);
        purchase.update(values, activeSupplierName(values.companyId(), values.supplierId()), products);
        applyWithholding(values, purchase);
        var saved = repository.saveAndFlush(purchase);
        publishRegistered(saved);
        auditOutbox.appendUpdated(before, saved, actorId);
        return withLinesLoaded(saved);
    }

    /**
     * Page of the list, already converted with {@code mapper} within the transaction, plus the totals of the
     * full filter. The order breaks ties by number and by {@code id} so that pagination is stable.
     */
    @Transactional(readOnly = true)
    public <T> PurchasePage<T> list(PurchaseQuery query, Function<Purchase, T> mapper) {
        Sort sort = query.sort() == PurchaseSort.DOCUMENT_DATE_ASC
            ? Sort.by(Sort.Order.asc("documentDate"), Sort.Order.asc("number"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.desc("documentDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
        var page = repository.findAll(PurchaseSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return new PurchasePage<>(PageResult.of(page, mapper), repository.calculateTotals(query));
    }

    /**
     * A supplier does not repeat an NCF: registering the same invoice twice would duplicate the debt, the stock and the
     * ITBIS. A draft can carry it. The lock queues two simultaneous registrations.
     *
     * @param idempotencyKey the creation's: its own retry is not a duplicate
     */
    private void requireNewNcf(PurchaseCommand values, UUID idempotencyKey) {
        if (values.status() != PurchaseStatus.REGISTERED || values.ncf() == null) return;
        repository.lock("purchase-ncf:" + values.companyId() + ":" + values.supplierId() + ":" + values.ncf());
        repository.findFirstByCompanyIdAndSupplierIdAndNcfAndStatus(values.companyId(), values.supplierId(), values.ncf(),
                PurchaseStatus.REGISTERED)
            .filter(purchase -> idempotencyKey == null || !idempotencyKey.equals(purchase.getIdempotencyKey()))
            .ifPresent(purchase -> {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                    PurchaseErrors.NCF_REPEATED.formatted(purchase.getNumber()));
            });
    }

    private void publishRegistered(Purchase saved) {
        if (saved.getStatus() != PurchaseStatus.REGISTERED) return;
        stockOutbox.appendRegistered(saved);
        recordedOutbox.appendRegistered(saved);
        if (saved.isPaidInCash()) paymentOutbox.paidInCash(saved);
    }

    /** When registering in cash, the payment's date is the document's. */
    private void applyWithholding(PurchaseCommand values, Purchase purchase) {
        if (values.withholding().isEmpty()) return;
        var errors = new ValidationErrors();
        var withholding = withholdings.createWithholding(values.withholding(), purchase, purchase.getDocumentDate(),
            errors);
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        purchase.withholdInCash(withholding);
    }

    /** The supplier must exist in the company and be active; its name is stored in the document. */
    private String activeSupplierName(long companyId, UUID supplierId) {
        var supplier = suppliers.findByCompanyIdAndId(companyId, supplierId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, PurchaseErrors.SUPPLIER_NOT_FOUND));
        if (supplier.getStatus() != SupplierStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, PurchaseErrors.SUPPLIER_INACTIVE);
        }
        return supplier.getName();
    }

    /** The lines are lazy: they are loaded before leaving the transaction ({@code open-in-view} is off). */
    private static Purchase withLinesLoaded(Purchase purchase) {
        purchase.getLines().size();
        return purchase;
    }
}
