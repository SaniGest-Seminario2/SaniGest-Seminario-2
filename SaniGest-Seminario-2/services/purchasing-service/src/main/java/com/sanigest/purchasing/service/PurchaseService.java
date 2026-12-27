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
 * Persistencia de compras, gastos y activos. No hace llamadas remotas: la identidad, la autorización y los productos
 * del catálogo los resuelve {@link PurchaseFacade} antes de abrir la transacción. El proveedor es local y se comprueba
 * aquí, en la misma transacción que la escritura.
 * <p>
 * Las entidades devueltas llevan las líneas ya cargadas: se convierten fuera de la transacción.
 * <p>
 * Registrar una compra con la mercancía recibida registra en el outbox, en la misma transacción, la entrada de
 * existencias de sus productos ({@link PurchaseStockOutbox}). Registrar de contado, además, el egreso para "Ingresos y
 * egresos" ({@link SupplierPaymentOutbox}).
 */
@Service
public class PurchaseService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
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
     * Alta idempotente. La comprobación previa de la clave cubre el reintento habitual; el índice único parcial
     * {@code uk_purchases_company_idempotency_key} cubre dos envíos simultáneos ({@link DuplicateIdempotencyKeyException}).
     *
     * @param productNames nombre de cada producto de las líneas, ya comprobados en el catálogo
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
     * Bloquea la fila y aplica concurrencia optimista con la versión que leyó el cliente. Solo se editan borradores:
     * un registro es inmutable. El flush inmediato deja la versión y la fecha nuevas en la entidad devuelta.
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
     * Página del listado, ya convertida con {@code mapper} dentro de la transacción, más los totales del filtro
     * completo. El orden desempata por número y por {@code id} para que la paginación sea estable.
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
     * Un proveedor no repite un NCF: registrar dos veces la misma factura duplicaría la deuda, las existencias y el ITBIS. Un
     * borrador sí puede llevarlo. El bloqueo pone en fila dos registros simultáneos.
     *
     * @param idempotencyKey la del alta: su propio reintento no es un duplicado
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

    /** Al registrar de contado, la fecha del pago es la del documento. */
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

    /** El proveedor debe existir en la empresa y estar activo; su nombre se guarda en el registro. */
    private String activeSupplierName(long companyId, UUID supplierId) {
        var supplier = suppliers.findByCompanyIdAndId(companyId, supplierId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, SUPPLIER_NOT_FOUND));
        if (supplier.getStatus() != SupplierStatus.ACTIVE) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, SUPPLIER_INACTIVE);
        }
        return supplier.getName();
    }

    /** Las líneas son perezosas: se cargan antes de salir de la transacción ({@code open-in-view} está apagado). */
    private static Purchase loaded(Purchase purchase) {
        purchase.getLines().size();
        return purchase;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
