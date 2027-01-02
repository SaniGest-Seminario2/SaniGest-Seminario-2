package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.query.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.policy.ManualPricePolicy;
import com.sanigest.billing.policy.QuotePolicy;
import com.sanigest.billing.service.QuoteService;
import com.sanigest.billing.utils.resolver.SaleReferenceResolver;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Quote use cases: authorization, customer and catalog <b>outside</b> the transaction, and then {@link QuoteService}.
 * Reading {@code INVOICES_READ}; writing {@code INVOICES_CREATE}: whoever invoices is whoever quotes. Setting a price by hand, also
 * {@code PRICES_OVERRIDE}.
 * The plan's invoice limit does not apply: it is counted when issuing.
 */
@Component
public class QuoteFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SaleReferenceResolver referenceResolver;
    private final InvoiceSenderClient companies;
    private final QuoteService service;
    private final BusinessCalendar calendar;

    public QuoteFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, InvoiceSenderClient companies,
            QuoteService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.referenceResolver = new SaleReferenceResolver(customers, products);
        this.companies = companies;
        this.service = service;
        this.calendar = calendar;
    }

    public Quote create(QuoteCommand command, UUID idempotencyKey, String authorization) {
        long companyId = command.companyId();
        var actor = currentUser.resolve(authorization);
        requireCreate(companyId, authorization);
        var existing = service.findByIdempotencyKey(companyId, idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }
        var references = resolveReferences(command, List.of(), authorization);
        String prefix = companies.quotePrefix(companyId, authorization);
        try {
            return service.create(references.values(), prefix, calendar.today(), references.customer(),
                references.items(), idempotencyKey, actor.userId());
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(companyId, idempotencyKey)
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, QuoteErrors.DUPLICATE_SUBMISSION));
        }
    }

    /** A quote that can no longer be edited is rejected before querying the customer and the catalog. */
    public Quote update(UUID quoteId, long expectedVersion, QuoteCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        requireCreate(command.companyId(), authorization);
        var current = service.get(command.companyId(), quoteId);
        QuoteService.requireOpen(current);
        var references = resolveReferences(command, current.getLines(), authorization);
        return service.update(quoteId, expectedVersion, references.values(), calendar.today(), references.customer(),
            references.items(), actor.userId());
    }

    public Quote changeStatus(long companyId, UUID quoteId, long expectedVersion, boolean rejected, String authorization) {
        var actor = currentUser.resolve(authorization);
        requireCreate(companyId, authorization);
        return service.changeStatus(companyId, quoteId, expectedVersion, rejected, actor.userId());
    }

    /**
     * It does not query the customer or the catalog again: the draft can be corrected, and issuing it checks that
     * they are still active and that there is stock.
     */
    public Quote convert(long companyId, UUID quoteId, long expectedVersion, String authorization) {
        var actor = currentUser.resolve(authorization);
        requireCreate(companyId, authorization);
        return service.convert(companyId, quoteId, expectedVersion, calendar.today(), actor.userId());
    }

    public Quote get(long companyId, UUID quoteId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_READ.name(), authorization);
        return service.get(companyId, quoteId);
    }

    public <T> PageResult<T> list(QuoteQuery query, String authorization, Function<Quote, T> mapper) {
        permissions.requirePermission(query.companyId(), BillingPermission.INVOICES_READ.name(), authorization);
        return service.list(query, mapper);
    }

    private void requireCreate(long companyId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_CREATE.name(), authorization);
    }

    /** @param values the quote with the customer's price on each line */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> items, QuoteCommand values) {}

    /** @param saved lines of the quote being edited; empty in a new one */
    private References resolveReferences(QuoteCommand requested, List<InvoiceLine> saved, String authorization) {
        if (ManualPricePolicy.setsPrices(requested.lines(), saved)) {
            permissions.requirePermission(requested.companyId(), BillingPermission.PRICES_OVERRIDE.name(), authorization);
        }
        var errors = new ValidationErrors();
        var customer = referenceResolver.findCustomer(requested.companyId(), requested.customerId(), authorization, errors);
        var items = referenceResolver.findItems(requested.companyId(), requested.lines(), authorization, errors);
        var values = requested.withLines(SaleReferenceResolver.withUnits(requested.lines(), items, errors));
        if (values.validUntil().isBefore(calendar.today())) errors.reject("validUntil", QuoteErrors.PAST_DATE);
        SaleReferenceResolver.throwIfInvalid(errors);

        // As in the invoice: the price is the customer's, unless it was set by hand.
        var priced = values.withLines(InvoiceLineCommand.withUnitPrices(values.lines(),
            referenceResolver.findPrices(values.companyId(), customer.orElseThrow(), calendar.today(), values.lines(), items, authorization)));
        QuotePolicy.validate(priced, errors);
        SaleReferenceResolver.throwIfInvalid(errors);
        return new References(customer.orElseThrow(), items, priced);
    }
}
