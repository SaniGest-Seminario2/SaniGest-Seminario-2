package com.sanigest.billing.service;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.QuoteCommand;
import com.sanigest.billing.dtos.QuoteQuery;
import com.sanigest.billing.entity.InvoiceLine;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.enums.QuoteStatus;
import com.sanigest.billing.repository.QuoteNumberSequence;
import com.sanigest.billing.repository.QuoteRepository;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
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
 * Quote persistence; no remote calls ({@link QuoteFacade} makes them first). The returned entities have their lines
 * already loaded.
 */
@Service
public class QuoteService {

    /** Same message if it does not exist, if it belongs to another company or if the id is not a UUID. */
    public static final String NOT_FOUND = "La cotización no existe en la empresa";
    static final String VERSION_CONFLICT = "La cotización fue modificada por otro usuario; recárgala antes de continuar";
    static final String REJECTED = "La cotización está rechazada; reábrala antes de continuar";
    static final String INVOICED = "La cotización ya se convirtió en factura y no se puede cambiar";
    static final String EXPIRED = "La cotización venció; edítela para ampliar su validez con los precios actuales";
    static final String NOT_REJECTED = "La cotización no está rechazada";

    private final QuoteRepository repository;
    private final QuoteNumberSequence numbers;
    private final InvoiceService invoices;

    public QuoteService(QuoteRepository repository, QuoteNumberSequence numbers, InvoiceService invoices) {
        this.repository = repository;
        this.numbers = numbers;
        this.invoices = invoices;
    }

    /** @throws DuplicateIdempotencyKeyException if another simultaneous submission with the same key won */
    @Transactional
    public Quote create(QuoteCommand values, String prefix, LocalDate today, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products, UUID idempotencyKey, UUID actorId) {
        var quote = Quote.create(values, numbers.next(values.companyId(), prefix), today, customer, products,
            idempotencyKey, actorId);
        try {
            return repository.saveAndFlush(quote);
        } catch (DataIntegrityViolationException e) {
            throw new DuplicateIdempotencyKeyException(e);
        }
    }

    @Transactional(readOnly = true)
    public Optional<Quote> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey).map(QuoteService::loaded);
    }

    @Transactional(readOnly = true)
    public Quote get(long companyId, UUID quoteId) {
        return loaded(repository.findByCompanyIdAndId(companyId, quoteId).orElseThrow(QuoteService::notFound));
    }

    /** What was quoted for each product: the invoice that comes out of the quote honors it. */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> prices(long companyId, UUID quoteId) {
        return InvoiceLine.prices(get(companyId, quoteId).getLines());
    }

    /** From most recent to oldest; {@code mapper} is applied within the transaction. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(QuoteQuery query, Function<Quote, T> mapper) {
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
        return PageResult.of(repository.findAll(QuoteRepository.matching(query),
            PageRequest.of(query.page(), query.size(), sort)), mapper);
    }

    /** An expired one too: saving with another validity reopens it, with today's prices. */
    @Transactional
    public Quote update(UUID quoteId, long expectedVersion, QuoteCommand values, LocalDate today, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products) {
        var quote = locked(values.companyId(), quoteId, expectedVersion);
        requireOpen(quote);
        quote.update(values, today, customer, products);
        return loaded(repository.saveAndFlush(quote));
    }

    /** @param rejected {@code true} if the customer rejected it; {@code false} to reopen it */
    @Transactional
    public Quote changeStatus(long companyId, UUID quoteId, long expectedVersion, boolean rejected) {
        var quote = locked(companyId, quoteId, expectedVersion);
        if (rejected) {
            requireOpen(quote);
            quote.reject();
        } else {
            if (quote.getStatus() != QuoteStatus.REJECTED) {
                throw conflict(quote.getStatus() == QuoteStatus.INVOICED ? INVOICED : NOT_REJECTED);
            }
            quote.reopen();
        }
        return loaded(repository.saveAndFlush(quote));
    }

    /**
     * Creates the invoice draft and marks the quote in the same transaction. If it was already converted it returns the
     * same one: repeating after a 504 does not create another invoice.
     */
    @Transactional
    public Quote convert(long companyId, UUID quoteId, long expectedVersion, LocalDate today, UUID actorId) {
        var quote = repository.findByCompanyIdAndIdForUpdate(companyId, quoteId).orElseThrow(QuoteService::notFound);
        if (quote.getStatus() == QuoteStatus.INVOICED) {
            return loaded(quote);
        }
        requireVersion(quote, expectedVersion);
        requireOpen(quote);
        if (quote.statusOn(today) == QuoteStatus.EXPIRED) {
            throw conflict(EXPIRED);
        }
        quote.invoicedAs(invoices.createDraft(quote, today, actorId));
        return loaded(repository.saveAndFlush(quote));
    }

    private Quote locked(long companyId, UUID quoteId, long expectedVersion) {
        var quote = repository.findByCompanyIdAndIdForUpdate(companyId, quoteId).orElseThrow(QuoteService::notFound);
        requireVersion(quote, expectedVersion);
        return quote;
    }

    private static void requireVersion(Quote quote, long expected) {
        if (quote.getVersion() != expected) throw conflict(VERSION_CONFLICT);
    }

    static void requireOpen(Quote quote) {
        if (quote.getStatus() != QuoteStatus.OPEN) {
            throw conflict(quote.getStatus() == QuoteStatus.INVOICED ? INVOICED : REJECTED);
        }
    }

    private static Quote loaded(Quote quote) {
        quote.getLines().size();
        return quote;
    }

    private static ServiceException conflict(String message) {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, message);
    }

    private static ServiceException notFound() {
        return new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND);
    }
}
