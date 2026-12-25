package com.sanigest.billing.service;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoicePage;
import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.UpdateInvoiceCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.messaging.InvoiceMailOutbox;
import com.sanigest.billing.messaging.InvoiceStockOutbox;
import com.sanigest.billing.messaging.SaleRecordedOutbox;
import com.sanigest.billing.enums.InvoiceSort;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.repository.InvoiceNumberSequence;
import com.sanigest.billing.repository.InvoiceQuota;
import com.sanigest.billing.repository.InvoiceRepository;
import com.sanigest.billing.repository.InvoiceSpecifications;
import com.sanigest.billing.repository.NcfSequence;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
 * Persistencia de facturas. No hace llamadas remotas: la identidad, la autorización, el cliente y los productos los
 * resuelve {@link InvoiceFacade} antes de abrir la transacción. El número interno y el NCF se asignan aquí, en la
 * misma transacción que la escritura: si se revierte, no se consumen.
 * <p>
 * Las entidades devueltas llevan las líneas ya cargadas: se convierten fuera de la transacción.
 * <p>
 * Emitir una factura (al crearla o desde un borrador) registra en el outbox, en la misma transacción, la salida de
 * existencias de sus productos ({@link InvoiceStockOutbox}), la venta para analítica ({@link SaleRecordedOutbox}) y,
 * si se pidió, el correo al cliente ({@link InvoiceMailOutbox}).
 */
@Service
public class InvoiceService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "La factura no existe en la empresa";
    static final String VERSION_CONFLICT = "La factura fue modificada por otro usuario; recárguela antes de guardar";
    static final String ALREADY_ISSUED = "La factura ya fue emitida y no se puede editar";

    private final InvoiceRepository repository;
    private final InvoiceNumberSequence numbers;
    private final NcfSequence ncfs;
    private final InvoiceQuota quota;
    private final InvoiceStockOutbox stockOutbox;
    private final InvoiceMailOutbox mailOutbox;
    private final SaleRecordedOutbox saleOutbox;

    public InvoiceService(InvoiceRepository repository, InvoiceNumberSequence numbers, NcfSequence ncfs,
            InvoiceQuota quota, InvoiceStockOutbox stockOutbox, InvoiceMailOutbox mailOutbox, SaleRecordedOutbox saleOutbox) {
        this.repository = repository;
        this.numbers = numbers;
        this.ncfs = ncfs;
        this.quota = quota;
        this.stockOutbox = stockOutbox;
        this.mailOutbox = mailOutbox;
        this.saleOutbox = saleOutbox;
    }

    /** Sin correo al cliente. Transaccional también: la llamada interna no pasa por el proxy. */
    @Transactional
    public Invoice create(CreateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId) {
        return create(command, customer, products, actorId, null);
    }

    /** Sin correo al cliente. */
    @Transactional
    public Invoice update(UpdateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products) {
        return update(command, customer, products, null);
    }

    /**
     * Alta idempotente. La comprobación previa de la clave cubre el reintento habitual; el índice único parcial
     * {@code uk_invoices_company_idempotency_key} cubre dos envíos simultáneos ({@link DuplicateIdempotencyKeyException}).
     */
    /** @param mailing correo al cliente si la factura se emite; {@code null} para no enviarlo */
    @Transactional
    public Invoice create(CreateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            UUID actorId, InvoiceMailing mailing) {
        var existing = repository.findByCompanyIdAndIdempotencyKey(command.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return loaded(existing.get());
        }
        var values = command.values();
        useQuotaIfIssued(values, command.invoicesPerMonth());
        var invoice = Invoice.create(command.invoiceId(), values, numbers.next(values.companyId()), ncfIfIssued(values), customer,
            products, command.idempotencyKey(), actorId);
        Invoice saved;
        try {
            saved = repository.saveAndFlush(invoice);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
        issued(saved, mailing);
        return loaded(saved);
    }

    @Transactional(readOnly = true)
    public Optional<Invoice> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(InvoiceService::loaded);
    }

    @Transactional(readOnly = true)
    public int issuedThisMonth(long companyId) {
        return quota.used(companyId);
    }

    @Transactional(readOnly = true)
    public Invoice get(long companyId, UUID invoiceId) {
        return loaded(repository.findByCompanyIdAndId(companyId, invoiceId).orElseThrow(InvoiceService::notFound));
    }

    /**
     * Bloquea la fila y aplica concurrencia optimista con la versión que leyó el cliente. Solo se editan borradores:
     * una factura emitida es inmutable. Emitir el borrador consume el siguiente NCF de la serie.
     */
    @Transactional
    public Invoice update(UpdateInvoiceCommand command, InvoiceCustomer customer, Map<UUID, CatalogItem> products,
            InvoiceMailing mailing) {
        var invoice = repository.findByCompanyIdAndIdForUpdate(command.companyId(), command.invoiceId())
            .orElseThrow(InvoiceService::notFound);
        if (invoice.getVersion() != command.expectedVersion()) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        if (invoice.getStatus() != InvoiceStatus.DRAFT) {
            throw alreadyIssued();
        }
        var values = command.values();
        useQuotaIfIssued(values, command.invoicesPerMonth());
        invoice.update(values, ncfIfIssued(values), customer, products);
        var saved = repository.saveAndFlush(invoice);
        issued(saved, mailing);
        return loaded(saved);
    }

    /**
     * Página del listado, ya convertida con {@code mapper} dentro de la transacción, más los totales del filtro
     * completo ({@code null} sin {@code withTotals}). El orden desempata por número y por {@code id} para que la paginación sea estable.
     */
    @Transactional(readOnly = true)
    public <T> InvoicePage<T> list(InvoiceQuery query, boolean withTotals, Function<Invoice, T> mapper) {
        Sort sort = query.sort() == InvoiceSort.ISSUE_DATE_ASC
            ? Sort.by(Sort.Order.asc("issueDate"), Sort.Order.asc("number"), Sort.Order.asc("id"))
            : Sort.by(Sort.Order.desc("issueDate"), Sort.Order.desc("number"), Sort.Order.asc("id"));
        var page = repository.findAll(InvoiceSpecifications.matching(query),
            PageRequest.of(query.page(), query.size(), sort));
        return new InvoicePage<>(PageResult.of(page, mapper), withTotals ? repository.totals(query) : null);
    }

    private void issued(Invoice saved, InvoiceMailing mailing) {
        if (saved.getStatus() != InvoiceStatus.ISSUED) {
            return;
        }
        stockOutbox.issued(saved);
        saleOutbox.issued(saved);
        if (mailing != null) {
            mailOutbox.issued(saved, mailing);
        }
    }

    static ServiceException alreadyIssued() {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ISSUED);
    }

    private void useQuotaIfIssued(InvoiceCommand values, int invoicesPerMonth) {
        if (values.status() == InvoiceStatus.ISSUED) {
            quota.use(values.companyId(), invoicesPerMonth);
        }
    }

    private String ncfIfIssued(InvoiceCommand values) {
        return values.status() == InvoiceStatus.ISSUED
            ? ncfs.next(values.companyId(), values.receiptType(), values.issueDate())
            : null;
    }

    /** Las líneas son perezosas: se cargan antes de salir de la transacción ({@code open-in-view} está apagado). */
    private static Invoice loaded(Invoice invoice) {
        invoice.getLines().size();
        return invoice;
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
