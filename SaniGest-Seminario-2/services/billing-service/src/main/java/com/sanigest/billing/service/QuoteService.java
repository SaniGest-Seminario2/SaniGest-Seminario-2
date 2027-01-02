package com.sanigest.billing.service;

import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.query.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.status.QuoteStatus;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.mappers.AuditSnapshotMapper;
import com.sanigest.billing.messaging.outbox.DocumentAuditOutbox;
import com.sanigest.billing.repository.QuoteRepository;
import com.sanigest.billing.repository.sequence.QuoteNumberSequence;
import com.sanigest.billing.utils.facade.QuoteFacade;
import com.sanigest.contract.audit.event.DocumentAuditedEvent.Action;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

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

    private final QuoteRepository repository;
    private final QuoteNumberSequence numbers;
    private final InvoiceService invoices;
    private final DocumentAuditOutbox auditOutbox;

    public QuoteService(QuoteRepository repository, QuoteNumberSequence numbers, InvoiceService invoices,
            DocumentAuditOutbox auditOutbox) {
        this.repository = repository;
        this.numbers = numbers;
        this.invoices = invoices;
        this.auditOutbox = auditOutbox;
    }

    /** @throws DuplicateIdempotencyKeyException if another simultaneous submission with the same key won */
    @Transactional
    public Quote create(QuoteCommand values, String prefix, LocalDate today, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products, UUID idempotencyKey, UUID actorId) {
        var quote = Quote.create(values, numbers.next(values.companyId(), prefix), today, customer, products,
            idempotencyKey, actorId);
        try {
            repository.saveAndFlush(quote);
        } catch (DataIntegrityViolationException exception) {
            throw new DuplicateIdempotencyKeyException(exception);
        }
        auditOutbox.append(Action.CREATED, DocumentSnapshot.empty(), quote, actorId);
        return quote;
    }

    @Transactional(readOnly = true)
    public Optional<Quote> findByIdempotencyKey(long companyId, UUID idempotencyKey) {
        return repository.findByCompanyIdAndIdempotencyKey(companyId, idempotencyKey)
            .map(QuoteService::withLinesLoaded);
    }

    @Transactional(readOnly = true)
    public Quote get(long companyId, UUID quoteId) {
        return withLinesLoaded(repository.findByCompanyIdAndId(companyId, quoteId).orElseThrow(QuoteErrors::notFound));
    }

    /** What was quoted for each product: the invoice that comes out of the quote honors it. */
    @Transactional(readOnly = true)
    public Map<UUID, SalePrice> getQuotedPrices(long companyId, UUID quoteId) {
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
            Map<UUID, CatalogItem> products, UUID actorId) {
        var quote = lockQuote(values.companyId(), quoteId, expectedVersion);
        requireOpen(quote);
        var before = AuditSnapshotMapper.of(quote);
        quote.update(values, today, customer, products);
        return saveAudited(Action.UPDATED, before, quote, actorId);
    }

    /** @param rejected {@code true} if the customer rejected it; {@code false} to reopen it */
    @Transactional
    public Quote changeStatus(long companyId, UUID quoteId, long expectedVersion, boolean rejected,
            UUID actorId) {
        var quote = lockQuote(companyId, quoteId, expectedVersion);
        var before = AuditSnapshotMapper.of(quote);
        if (rejected) {
            requireOpen(quote);
            quote.reject();
        } else {
            if (quote.getStatus() != QuoteStatus.REJECTED) {
                throw versionConflict(quote.getStatus() == QuoteStatus.INVOICED ? QuoteErrors.INVOICED
                    : QuoteErrors.NOT_REJECTED);
            }
            quote.reopen();
        }
        return saveAudited(rejected ? Action.REJECTED : Action.UPDATED, before, quote, actorId);
    }

    /**
     * Creates the invoice draft and marks the quote in the same transaction. If it was already converted it returns the
     * same one: repeating after a 504 does not create another invoice.
     */
    @Transactional
    public Quote convert(long companyId, UUID quoteId, long expectedVersion, LocalDate today, UUID actorId) {
        var quote = repository.findByCompanyIdAndIdForUpdate(companyId, quoteId).orElseThrow(QuoteErrors::notFound);
        if (quote.getStatus() == QuoteStatus.INVOICED) {
            return withLinesLoaded(quote);
        }
        requireVersion(quote, expectedVersion);
        requireOpen(quote);
        if (quote.statusOn(today) == QuoteStatus.EXPIRED) {
            throw versionConflict(QuoteErrors.EXPIRED);
        }
        var before = AuditSnapshotMapper.of(quote);
        quote.invoicedAs(invoices.createDraft(quote, today, actorId));
        return saveAudited(Action.UPDATED, before, quote, actorId);
    }

    private Quote saveAudited(Action action, DocumentSnapshot before, Quote quote, UUID actorId) {
        var saved = repository.saveAndFlush(quote);
        auditOutbox.append(action, before, saved, actorId);
        return withLinesLoaded(saved);
    }

    private Quote lockQuote(long companyId, UUID quoteId, long expectedVersion) {
        var quote = repository.findByCompanyIdAndIdForUpdate(companyId, quoteId).orElseThrow(QuoteErrors::notFound);
        requireVersion(quote, expectedVersion);
        return quote;
    }

    private static void requireVersion(Quote quote, long expected) {
        if (quote.getVersion() != expected) throw versionConflict(QuoteErrors.VERSION_CONFLICT);
    }

    public static void requireOpen(Quote quote) {
        if (quote.getStatus() != QuoteStatus.OPEN) {
            throw versionConflict(quote.getStatus() == QuoteStatus.INVOICED ? QuoteErrors.INVOICED
                : QuoteErrors.REJECTED);
        }
    }

    private static Quote withLinesLoaded(Quote quote) {
        quote.getLines().size();
        return quote;
    }

    private static ServiceException versionConflict(String message) {
        return new ServiceException(ErrorCode.ALREADY_EXISTS, message);
    }
}
