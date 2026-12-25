package com.sanigest.purchasing.service;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.IncomingInvoice;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.ReceivedInvoiceView;
import com.sanigest.purchasing.dtos.ReceivedInvoiceView.PurchaseLink;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.ReceivedInvoiceStatus;
import com.sanigest.purchasing.repository.ReceivedInvoiceRepository;
import com.sanigest.purchasing.repository.ReceivedInvoiceSpecifications;
import com.sanigest.purchasing.repository.SupplierRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Facturas electrónicas recibidas. Cada método es una transacción corta; la respuesta se envía fuera, en
 * {@link ReceivedInvoiceResponder}.
 * <p>
 * La compra no guarda de qué factura viene: se reconoce por el RNC del proveedor y el e-NCF. Así también cuenta la que se
 * registró a mano.
 */
@Service
public class ReceivedInvoiceService {

    public static final String NOT_FOUND = "La factura recibida no existe en la empresa";
    static final String ALREADY_ANSWERED = "La factura ya fue respondida";
    static final String HAS_PURCHASE = "decision: Ya está registrada como %s: no se puede rechazar";
    static final String SUPPLIER_NOT_FOUND = "supplierId: El proveedor no existe en la empresa";
    static final String SUPPLIER_WITHOUT_TAX_ID = "supplierId: El proveedor no tiene RNC ni cédula";
    /** Más que el tiempo máximo de un envío. */
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration RETRY = Duration.ofMinutes(1);

    private final ReceivedInvoiceRepository repository;
    private final SupplierRepository suppliers;
    private final Clock clock;

    public ReceivedInvoiceService(ReceivedInvoiceRepository repository, SupplierRepository suppliers, Clock clock) {
        this.repository = repository;
        this.suppliers = suppliers;
        this.clock = clock;
    }

    /** Guarda una factura que llegó. Repetirla (mismo emisor y e-NCF) devuelve la que ya estaba. */
    @Transactional
    public ReceivedInvoiceView receive(long companyId, IncomingInvoice document) {
        var invoice = repository.findByCompanyIdAndIssuerTaxIdAndNcf(companyId, document.issuerTaxId(), document.ncf())
            .orElseGet(() -> repository.save(new ReceivedInvoice(companyId, document, now())));
        return view(invoice);
    }

    /** Proveedor que hace de emisor en una simulación. */
    @Transactional(readOnly = true)
    public Supplier issuer(long companyId, UUID supplierId) {
        var supplier = suppliers.findByCompanyIdAndId(companyId, supplierId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, SUPPLIER_NOT_FOUND));
        if (supplier.getTaxId() == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, SUPPLIER_WITHOUT_TAX_ID);
        }
        return supplier;
    }

    /** Las más recientes primero. No carga las líneas. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(ReceivedInvoiceQuery query, Function<ReceivedInvoiceView, T> mapper) {
        var page = repository.findAll(ReceivedInvoiceSpecifications.matching(query), PageRequest.of(query.page(),
            query.size(), Sort.by(Sort.Order.desc("receivedAt"), Sort.Order.asc("id"))));
        var views = views(query.companyId(), page.getContent());
        return PageResult.of(page, invoice -> mapper.apply(views.get(invoice.getId())));
    }

    @Transactional(readOnly = true)
    public ReceivedInvoiceView get(long companyId, UUID id) {
        return view(repository.findByCompanyIdAndId(companyId, id).orElseThrow(ReceivedInvoiceService::notFound));
    }

    /** @param rejection motivo del rechazo; {@code null} si se aprueba */
    @Transactional
    public ReceivedInvoiceView respond(long companyId, UUID id, String rejection, UUID actorId, String actorName) {
        var invoice = repository.findForUpdate(id).filter(r -> r.getCompanyId() == companyId)
            .orElseThrow(ReceivedInvoiceService::notFound);
        if (invoice.getStatus() != ReceivedInvoiceStatus.PENDING) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ANSWERED);
        }
        var view = view(invoice);
        if (rejection != null && view.purchase() != null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, HAS_PURCHASE.formatted(view.purchase().number()));
        }
        invoice.respond(rejection, actorId, actorName, now());
        return view;
    }

    @Transactional(readOnly = true)
    public List<UUID> dueResponses(int limit) {
        return repository.findDue(now(), Limit.of(limit));
    }

    /** Toma el envío si sigue pendiente; vacío si otro proceso se adelantó. */
    @Transactional
    public Optional<ReceivedInvoice> claimResponse(UUID id) {
        var row = repository.findForUpdate(id)
            .filter(r -> r.getNextAttemptAt() != null && !r.getNextAttemptAt().isAfter(now()));
        row.ifPresent(r -> r.retryAt(now().plus(LEASE)));
        return row;
    }

    @Transactional
    public void responseSent(UUID id) {
        repository.findForUpdate(id).orElseThrow().responseSent(now());
    }

    @Transactional
    public void postponeResponse(UUID id) {
        repository.findForUpdate(id).orElseThrow().retryAt(now().plus(RETRY));
    }

    private ReceivedInvoiceView view(ReceivedInvoice invoice) {
        invoice.getLines().size();
        return views(invoice.getCompanyId(), List.of(invoice)).get(invoice.getId());
    }

    /** Proveedor y compra de cada factura, en dos consultas para toda la página. */
    private Map<UUID, ReceivedInvoiceView> views(long companyId, List<ReceivedInvoice> invoices) {
        if (invoices.isEmpty()) return Map.of();
        var taxIds = invoices.stream().map(ReceivedInvoice::getIssuerTaxId).distinct().toList();
        // El índice único (company_id, tax_id) garantiza uno por documento.
        Map<String, UUID> supplierIds = suppliers.findByCompanyIdAndTaxIdIn(companyId, taxIds).stream()
            .collect(Collectors.toMap(Supplier::getTaxId, Supplier::getId));
        List<PurchaseLink> purchases = supplierIds.isEmpty() ? List.of() : repository.findPurchases(companyId,
            supplierIds.values(), invoices.stream().map(ReceivedInvoice::getNcf).distinct().toList());
        return invoices.stream().collect(Collectors.toMap(ReceivedInvoice::getId, invoice -> {
            UUID supplierId = supplierIds.get(invoice.getIssuerTaxId());
            var purchase = purchases.stream()
                .filter(p -> p.supplierId().equals(supplierId) && p.ncf().equals(invoice.getNcf())).findFirst().orElse(null);
            return new ReceivedInvoiceView(invoice, supplierId, purchase);
        }));
    }

    private Instant now() {
        // PostgreSQL guarda microsegundos.
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
