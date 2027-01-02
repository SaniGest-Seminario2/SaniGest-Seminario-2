package com.sanigest.purchasing.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.integration.IncomingInvoice;
import com.sanigest.purchasing.dtos.query.ReceivedInvoiceQuery;
import com.sanigest.purchasing.dtos.view.ReceivedInvoiceView;
import com.sanigest.purchasing.dtos.view.ReceivedInvoiceView.PurchaseLink;
import com.sanigest.purchasing.entity.ReceivedInvoice;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.status.ReceivedInvoiceStatus;
import com.sanigest.purchasing.exceptions.ReceivedInvoiceErrors;
import com.sanigest.purchasing.repository.ReceivedInvoiceRepository;
import com.sanigest.purchasing.repository.SupplierRepository;
import com.sanigest.purchasing.utils.specification.ReceivedInvoiceSpecifications;
import com.sanigest.purchasing.worker.ReceivedInvoiceResponder;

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
 * Received electronic invoices. Each method is a short transaction; the response is sent outside, in
 * {@link ReceivedInvoiceResponder}.
 * <p>
 * The purchase does not store which invoice it comes from: it is recognized by the supplier's RNC and the e-NCF. That way
 * one registered by hand also counts.
 */
@Service
public class ReceivedInvoiceService {

    /** More than the maximum time of a send. */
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

    /** Saves an invoice that arrived. Repeating it (same issuer and e-NCF) returns the one that was already there. */
    @Transactional
    public ReceivedInvoiceView receive(long companyId, IncomingInvoice document) {
        var invoice = repository.findByCompanyIdAndIssuerTaxIdAndNcf(companyId, document.issuerTaxId(), document.ncf())
            .orElseGet(() -> repository.save(new ReceivedInvoice(companyId, document, now())));
        return toView(invoice);
    }

    /** Supplier that acts as the issuer in a simulation. */
    @Transactional(readOnly = true)
    public Supplier requireIssuer(long companyId, UUID supplierId) {
        var supplier = suppliers.findByCompanyIdAndId(companyId, supplierId)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, ReceivedInvoiceErrors.SUPPLIER_NOT_FOUND));
        if (supplier.getTaxId() == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ReceivedInvoiceErrors.SUPPLIER_WITHOUT_TAX_ID);
        }
        return supplier;
    }

    /** The most recent first. It does not load the lines. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(ReceivedInvoiceQuery query, Function<ReceivedInvoiceView, T> mapper) {
        var page = repository.findAll(ReceivedInvoiceSpecifications.matching(query), PageRequest.of(query.page(),
            query.size(), Sort.by(Sort.Order.desc("receivedAt"), Sort.Order.asc("id"))));
        var views = toViews(query.companyId(), page.getContent());
        return PageResult.of(page, invoice -> mapper.apply(views.get(invoice.getId())));
    }

    @Transactional(readOnly = true)
    public ReceivedInvoiceView get(long companyId, UUID id) {
        return toView(repository.findByCompanyIdAndId(companyId, id).orElseThrow(ReceivedInvoiceErrors::notFound));
    }

    /** @param rejection reason for the rejection; {@code null} if it is approved */
    @Transactional
    public ReceivedInvoiceView respond(long companyId, UUID id, String rejection, UUID actorId, String actorName) {
        var invoice = repository.findForUpdate(id)
            .filter(receivedInvoice -> receivedInvoice.getCompanyId() == companyId)
            .orElseThrow(ReceivedInvoiceErrors::notFound);
        if (invoice.getStatus() != ReceivedInvoiceStatus.PENDING) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ReceivedInvoiceErrors.ALREADY_ANSWERED);
        }
        var view = toView(invoice);
        if (rejection != null && view.purchase() != null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ReceivedInvoiceErrors.HAS_PURCHASE.formatted(view.purchase().number()));
        }
        invoice.respond(rejection, actorId, actorName, now());
        return view;
    }

    @Transactional(readOnly = true)
    public List<UUID> dueResponses(int limit) {
        return repository.findDue(now(), Limit.of(limit));
    }

    /** Takes the submission if it is still pending; empty if another process got there first. */
    @Transactional
    public Optional<ReceivedInvoice> claimResponse(UUID id) {
        var row = repository.findForUpdate(id)
            .filter(receivedInvoice -> receivedInvoice.getNextAttemptAt() != null && !receivedInvoice.getNextAttemptAt()
                .isAfter(now()));
        row.ifPresent(receivedInvoice -> receivedInvoice.retryAt(now().plus(LEASE)));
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

    private ReceivedInvoiceView toView(ReceivedInvoice invoice) {
        invoice.getLines().size();
        return toViews(invoice.getCompanyId(), List.of(invoice)).get(invoice.getId());
    }

    /** Supplier and purchase of each invoice, in two queries for the whole page. */
    private Map<UUID, ReceivedInvoiceView> toViews(long companyId, List<ReceivedInvoice> invoices) {
        if (invoices.isEmpty()) return Map.of();
        var taxIds = invoices.stream().map(ReceivedInvoice::getIssuerTaxId).distinct().toList();
        // The unique index (company_id, tax_id) guarantees one per document.
        Map<String, UUID> supplierIds = suppliers.findByCompanyIdAndTaxIdIn(companyId, taxIds).stream()
            .collect(Collectors.toMap(Supplier::getTaxId, Supplier::getId));
        List<PurchaseLink> purchases = supplierIds.isEmpty() ? List.of() : repository.findPurchases(companyId,
            supplierIds.values(), invoices.stream().map(ReceivedInvoice::getNcf).distinct().toList());
        return invoices.stream().collect(Collectors.toMap(ReceivedInvoice::getId, invoice -> {
            UUID supplierId = supplierIds.get(invoice.getIssuerTaxId());
            var purchase = purchases.stream()
                .filter(purchaseLink -> purchaseLink.supplierId().equals(supplierId) && purchaseLink.ncf()
                    .equals(invoice.getNcf())).findFirst().orElse(null);
            return new ReceivedInvoiceView(invoice, supplierId, purchase);
        }));
    }

    private Instant now() {
        // PostgreSQL stores microseconds.
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
