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
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Persistencia de cotizaciones; sin llamadas remotas (las hace {@link QuoteFacade} antes). Las entidades devueltas llevan
 * las líneas ya cargadas.
 */
@Service
public class QuoteService {

    /** Mismo mensaje si no existe, si es de otra empresa o si el id no es un UUID. */
    public static final String NOT_FOUND = "La cotización no existe en la empresa";
    static final String VERSION_CONFLICT = "La cotización fue modificada por otro usuario; recárguela antes de continuar";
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

    /** @throws DuplicateIdempotencyKeyException si otro envío simultáneo con la misma clave ganó */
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

    /** Lo que se cotizó por cada producto: lo respeta la factura que sale de la cotización. */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> prices(long companyId, UUID quoteId) {
        // Un producto repetido lleva el mismo precio en todas sus líneas: el del catálogo al cotizar.
        return get(companyId, quoteId).getLines().stream()
            .collect(Collectors.toMap(InvoiceLine::getProductId, InvoiceLine::getUnitPrice, (first, same) -> first));
    }

    /** De la más reciente a la más antigua; {@code mapper} se aplica dentro de la transacción. */
    @Transactional(readOnly = true)
    public <T> PageResult<T> list(QuoteQuery query, Function<Quote, T> mapper) {
        var sort = Sort.by(Sort.Order.desc("createdAt"), Sort.Order.asc("id"));
        return PageResult.of(repository.findAll(QuoteRepository.matching(query),
            PageRequest.of(query.page(), query.size(), sort)), mapper);
    }

    /** También una vencida: guardar con otra validez la vuelve a abrir, con los precios de hoy. */
    @Transactional
    public Quote update(UUID quoteId, long expectedVersion, QuoteCommand values, LocalDate today, InvoiceCustomer customer,
            Map<UUID, CatalogItem> products) {
        var quote = locked(values.companyId(), quoteId, expectedVersion);
        requireOpen(quote);
        quote.update(values, today, customer, products);
        return loaded(repository.saveAndFlush(quote));
    }

    /** @param rejected {@code true} si el cliente la rechazó; {@code false} para reabrirla */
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
     * Crea el borrador de factura y marca la cotización en la misma transacción. Ya convertida devuelve la misma: repetir
     * tras un 504 no crea otra factura.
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
