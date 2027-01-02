package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.query.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.exceptions.RecurringInvoiceErrors;
import com.sanigest.billing.policy.ManualPricePolicy;
import com.sanigest.billing.policy.RecurringInvoicePolicy;
import com.sanigest.billing.scheduler.RecurringInvoiceScheduler;
import com.sanigest.billing.service.RecurringInvoiceService;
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
 * Recurring invoice use cases: authorization, customer and catalog <b>outside</b> the transaction, and then
 * {@link RecurringInvoiceService}. Reading {@code INVOICES_READ}; writing {@code INVOICES_CREATE} and, to set
 * a price by hand, {@code PRICES_OVERRIDE}.
 * {@link RecurringInvoiceScheduler} creates the drafts without a user: that is why the price is set here, when saving.
 */
@Component
public class RecurringInvoiceFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SaleReferenceResolver referenceResolver;
    private final RecurringInvoiceService service;
    private final BusinessCalendar calendar;

    public RecurringInvoiceFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, RecurringInvoiceService service,
            BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.referenceResolver = new SaleReferenceResolver(customers, products);
        this.service = service;
        this.calendar = calendar;
    }

    public RecurringInvoice create(RecurringInvoiceCommand command, UUID idempotencyKey, String authorization) {
        long companyId = command.companyId();
        var actor = currentUser.resolve(authorization);
        requireCreate(companyId, authorization);
        var existing = service.findByIdempotencyKey(companyId, idempotencyKey);
        if (existing.isPresent()) {
            return existing.get();
        }
        var references = resolveReferences(command, List.of(), authorization);
        try {
            return service.create(references.values(), references.customer(), references.items(), idempotencyKey,
                actor.userId());
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(companyId, idempotencyKey)
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, RecurringInvoiceErrors.DUPLICATE_SUBMISSION));
        }
    }

    public RecurringInvoice update(UUID id, long expectedVersion, RecurringInvoiceCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        requireCreate(command.companyId(), authorization);
        var references = resolveReferences(command, service.get(command.companyId(), id).getLines(), authorization);
        return service.update(id, expectedVersion, references.values(), references.customer(), references.items(),
            actor.userId());
    }

    public RecurringInvoice changeStatus(long companyId, UUID id, long expectedVersion, boolean paused,
            String authorization) {
        var actor = currentUser.resolve(authorization);
        requireCreate(companyId, authorization);
        return service.changeStatus(companyId, id, expectedVersion, paused, calendar.today(), actor.userId());
    }

    public RecurringInvoice get(long companyId, UUID id, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_READ.name(), authorization);
        return service.get(companyId, id);
    }

    public <T> PageResult<T> list(RecurringInvoiceQuery query, String authorization, Function<RecurringInvoice, T> mapper) {
        permissions.requirePermission(query.companyId(), BillingPermission.INVOICES_READ.name(), authorization);
        return service.list(query, mapper);
    }

    private void requireCreate(long companyId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_CREATE.name(), authorization);
    }

    /** @param values the fields with the customer's price on each line */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> items, RecurringInvoiceCommand values) {}

    /** @param saved lines of the recurring invoice being edited; empty in a new one */
    private References resolveReferences(RecurringInvoiceCommand requested, List<InvoiceLine> saved, String authorization) {
        if (ManualPricePolicy.setsPrices(requested.lines(), saved)) {
            permissions.requirePermission(requested.companyId(), BillingPermission.PRICES_OVERRIDE.name(), authorization);
        }
        var errors = new ValidationErrors();
        var customer = referenceResolver.findCustomer(requested.companyId(), requested.customerId(), authorization, errors);
        var items = referenceResolver.findItems(requested.companyId(), requested.lines(), authorization, errors);
        var values = requested.withLines(SaleReferenceResolver.withUnits(requested.lines(), items, errors));
        if (values.nextDate().isBefore(calendar.today())) errors.reject("nextDate", QuoteErrors.PAST_DATE);
        SaleReferenceResolver.throwIfInvalid(errors);

        // As in the invoice: the price is the customer's, unless it was set by hand.
        var priced = values.withLines(InvoiceLineCommand.withUnitPrices(values.lines(),
            referenceResolver.findPrices(values.companyId(), customer.orElseThrow(), values.nextDate(), values.lines(), items, authorization)));
        RecurringInvoicePolicy.validate(priced, errors);
        SaleReferenceResolver.throwIfInvalid(errors);
        return new References(customer.orElseThrow(), items, priced);
    }
}
