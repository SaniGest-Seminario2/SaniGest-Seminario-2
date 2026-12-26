package com.sanigest.billing.service;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.RecurringInvoiceStatus;
import com.sanigest.billing.repository.RecurringInvoiceRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de facturas recurrentes y creación de sus borradores; sin llamadas remotas (las hace
 * {@link RecurringInvoiceFacade} antes). Las entidades devueltas llevan las líneas ya cargadas.
 */
@Service
public class RecurringInvoiceService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "La factura recurrente no existe en la empresa";
    static final String VERSION_CONFLICT =
        "La factura recurrente fue modificada por otro usuario; recárguela antes de continuar";
    static final String WRONG_STATUS = "El estado de la factura recurrente no permite esta operación";

    private final RecurringInvoiceRepository repository;
    private final InvoiceService invoices;

    public RecurringInvoiceService(RecurringInvoiceRepository repository, InvoiceService invoices) {
        this.repository = repository;
        this.invoices = invoices;
    }

    /** @throws DuplicateIdempotencyKeyException si otro envío simultáneo con la misma clave ganó */
    @Transactional
    public RecurringInvoice create(RecurringInvoiceCommand values, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID idempotencyKey, UUID actorId) {
        try {
            return repository.saveAndFlush(RecurringInvoice.create(values, customer, products, idempotencyKey, actorId));
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
    }

    @Transactional(readOnly = true)
    public Optional<RecurringInvoice> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(RecurringInvoiceService::loaded);
    }

    @Transactional(readOnly = true)
    public RecurringInvoice get(long companyId, UUID id) {
        return loaded(repository.findByCompanyIdAndId(companyId, id).orElseThrow(RecurringInvoiceService::notFound));
    }

    /** De la más reciente a la más antigua; {@code mapper} se aplica dentro de la transacción. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(RecurringInvoiceQuery query, Function<RecurringInvoice, T> mapper) {
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
        return PageResult.of(repository.findAll(RecurringInvoiceRepository.matching(query),
            PageRequest.of(query.page(), query.size(), sort)), mapper);
    }

    @Transactional
    public RecurringInvoice update(UUID id, long expectedVersion, RecurringInvoiceCommand values, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products) {
        var recurring = locked(values.companyId(), id, expectedVersion);
        recurring.update(values, customer, products);
        return loaded(repository.saveAndFlush(recurring));
    }

    /** @param paused {@code true} para dejar de facturar; {@code false} para reanudar desde hoy */
    @Transactional
    public RecurringInvoice changeStatus(long companyId, UUID id, long expectedVersion, boolean paused, LocalDate today) {
        var recurring = locked(companyId, id, expectedVersion);
        if (recurring.getStatus() != (paused ? RecurringInvoiceStatus.ACTIVE : RecurringInvoiceStatus.PAUSED)) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, WRONG_STATUS);
        }
        if (paused) recurring.pause();
        else recurring.resume(today);
        return loaded(repository.saveAndFlush(recurring));
    }

    /** Las activas, de cualquier empresa, cuya fecha llegó. */
    @Transactional(readOnly = true)
    public List<UUID> dueIds(LocalDate today, int max) {
        return repository.findDueIds(today, Limit.of(max));
    }

    /**
     * Crea el borrador de la próxima fecha y avanza, en la misma transacción. Tras una caída del servicio quedan varias
     * fechas pendientes: cada llamada crea una, con su propia fecha.
     *
     * @return {@code false} si ya no hay nada que crear (otra instancia lo hizo, o la pausaron)
     */
    @Transactional
    public boolean createDueDraft(UUID id, LocalDate today) {
        var recurring = repository.findByIdForUpdate(id).orElse(null);
        if (recurring == null || !recurring.isDueOn(today)) {
            return false;
        }
        recurring.invoicedAs(invoices.createDraft(recurring));
        repository.saveAndFlush(recurring);
        return true;
    }

    private RecurringInvoice locked(long companyId, UUID id, long expectedVersion) {
        var recurring = repository.findByCompanyIdAndIdForUpdate(companyId, id)
            .orElseThrow(RecurringInvoiceService::notFound);
        if (recurring.getVersion() != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        return recurring;
    }

    private static RecurringInvoice loaded(RecurringInvoice recurring) {
        recurring.getLines().size();
        return recurring;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
