package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.PurchaseCommand;
import com.sanigest.purchasing.dtos.PurchasePage;
import com.sanigest.purchasing.dtos.PurchaseQuery;
import com.sanigest.purchasing.dtos.UpdatePurchaseCommand;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.PurchaseSort;
import com.sanigest.purchasing.messaging.PurchaseRecordedOutbox;
import com.sanigest.purchasing.messaging.PurchaseStockOutbox;
import com.sanigest.purchasing.messaging.SupplierPaymentOutbox;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.SupplierStatus;
import com.sanigest.purchasing.repository.PurchaseNumberSequence;
import com.sanigest.purchasing.repository.PurchaseRepository;
import com.sanigest.purchasing.repository.PurchaseSpecifications;
import com.sanigest.purchasing.repository.SupplierRepository;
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

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "El registro no existe en la empresa";
    static final String VERSION_CONFLICT = "El registro fue modificado por otro usuario; recárgalo antes de guardar";
    static final String ALREADY_REGISTERED = "El registro ya fue registrado y no se puede editar";
    static final String NCF_REPEATED = "ncf: Ya está registrado con este proveedor en %s";
    static final String SUPPLIER_NOT_FOUND = "supplierId: El proveedor no existe en la empresa";
    static final String SUPPLIER_INACTIVE = "supplierId: El proveedor está inactivo";

    private final PurchaseRepository repository;
    private final SupplierRepository suppliers;
    private final PurchaseNumberSequence numbers;
    private final PurchaseStockOutbox stockOutbox;
    private final PurchaseRecordedOutbox recordedOutbox;
    private final SupplierPaymentOutbox paymentOutbox;
    private final WithholdingService withholdings;

    public PurchaseService(PurchaseRepository repository, SupplierRepository suppliers,
            PurchaseNumberSequence numbers, PurchaseStockOutbox stockOutbox,
            PurchaseRecordedOutbox recordedOutbox, SupplierPaymentOutbox paymentOutbox,
            WithholdingService withholdings) {
        this.repository = repository;
        this.suppliers = suppliers;
        this.numbers = numbers;
        this.stockOutbox = stockOutbox;
        this.recordedOutbox = recordedOutbox;
        this.paymentOutbox = paymentOutbox;
        this.withholdings = withholdings;
    }

    /**
     * Idempotent creation. The previous check of the key covers the usual retry; the partial unique index
     * {@code uk_purchases_company_idempotency_key} covers two simultaneous submissions
     * ({@link DuplicateIdempotencyKeyException}).
     *
     * @param productNames name of each product of the lines, already checked in the catalog
     */
    @Transactional
    public Purchase create(CreatePurchaseCommand command, Map<UUID, String> productNames, UUID actorId) {
        var existing = repository.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return loaded(existing.get());
        }
        var values = command.values();
        String supplierName = activeSupplierName(values.companyId(), values.supplierId());
        requireNewNcf(values, command.idempotencyKey());
        var purchase = Purchase.create(values, numbers.next(values.companyId()), supplierName, productNames,
            command.idempotencyKey(), actorId);
        withhold(values, purchase);
        Purchase saved;
        try {
            saved = repository.saveAndFlush(purchase);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        registered(saved);
        return loaded(saved);
    }

    @Transactional(readOnly = true)
    public Optional<Purchase> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(PurchaseService::loaded);
    }

    @Transactional(readOnly = true)
    public Purchase get(long companyId, UUID purchaseId) {
        return loaded(repository.findByCompanyIdAndId(companyId, purchaseId).filter(p -> !p.isOpeningBalance())
            .orElseThrow(PurchaseService::notFound));
    }

    /**
     * Locks the row and applies optimistic concurrency with the version the client read. Only drafts are edited: a
     * registered document is immutable. The immediate flush leaves the new version and date in the returned entity.
     */
    @Transactional
    public Purchase update(UpdatePurchaseCommand command, Map<UUID, String> productNames) {
        var purchase = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.purchaseId())
            .orElseThrow(PurchaseService::notFound);
        if (purchase.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        if (purchase.getStatus() != PurchaseStatus.DRAFT) {
            throw alreadyRegistered();
        }
        var values = command.values();
        requireNewNcf(values, null);
        purchase.update(values, activeSupplierName(values.companyId(), values.supplierId()), productNames);
        withhold(values, purchase);
        var saved = repository.saveAndFlush(purchase);
        registered(saved);
        return loaded(saved);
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
        return new PurchasePage<>(PageResult.of(page, mapper), repository.totals(query));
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
            .filter(p -> idempotencyKey == null || !idempotencyKey.equals(p.getIdempotencyKey()))
            .ifPresent(p -> {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NCF_REPEATED.formatted(p.getNumber()));
            });
    }

    private void registered(Purchase saved) {
        if (saved.getStatus() != PurchaseStatus.REGISTERED) return;
        stockOutbox.registered(saved);
        recordedOutbox.registered(saved);
        if (saved.isPaidInCash()) paymentOutbox.paidInCash(saved);
    }

    /** When registering in cash, the payment's date is the document's. */
    private void withhold(PurchaseCommand values, Purchase purchase) {
        if (values.withholding().isEmpty()) return;
        var errors = new ValidationErrors();
        var withholding = withholdings.withhold(values.withholding(), purchase, purchase.getDocumentDate(), errors);
        if (errors.hasErrors()) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        purchase.withholdInCash(withholding);
    }

    static ServiceException alreadyRegistered() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_REGISTERED);
    }

    /** The supplier must exist in the company and be active; its name is stored in the document. */
    private String activeSupplierName(long companyId, UUID supplierId) {
        var supplier = suppliers.findByCompanyIdAndId(companyId, supplierId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, SUPPLIER_NOT_FOUND));
        if (supplier.getStatus() != SupplierStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, SUPPLIER_INACTIVE);
        }
        return supplier.getName();
    }

    /** The lines are lazy: they are loaded before leaving the transaction ({@code open-in-view} is off). */
    private static Purchase loaded(Purchase purchase) {
        purchase.getLines().size();
        return purchase;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
