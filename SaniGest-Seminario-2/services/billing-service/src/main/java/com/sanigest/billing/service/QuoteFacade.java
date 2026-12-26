package com.sanigest.billing.service;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.QuoteCommand;
import com.sanigest.billing.dtos.QuoteQuery;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.policy.QuotePolicy;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Casos de uso de cotizaciones: autorización, cliente y catálogo <b>fuera</b> de la transacción, y después
 * {@link QuoteService}. Lectura {@code INVOICES_READ}; escritura {@code INVOICES_CREATE}: quien factura es quien cotiza.
 * El límite de facturas del plan no se aplica: se cuenta al emitir.
 */
@Component
public class QuoteFacade {

    static final String PAST_DATE = "No puede ser anterior a hoy";
    static final String DUPLICATE_SUBMISSION = "La cotización ya se está registrando; recargue el listado";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SaleReferences lookups;
    private final InvoiceSenderClient companies;
    private final QuoteService service;
    private final BusinessCalendar calendar;

    public QuoteFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, InvoiceSenderClient companies,
            QuoteService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.lookups = new SaleReferences(customers, products);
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
        var references = references(command, authorization);
        String prefix = companies.quotePrefix(companyId, authorization);
        try {
            return service.create(references.values(), prefix, calendar.today(), references.customer(),
                references.items(), idempotencyKey, actor.userId());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(companyId, idempotencyKey)
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /** Una cotización que ya no se edita se rechaza antes de consultar el cliente y el catálogo. */
    public Quote update(UUID quoteId, long expectedVersion, QuoteCommand command, String authorization) {
        requireCreate(command.companyId(), authorization);
        QuoteService.requireOpen(service.get(command.companyId(), quoteId));
        var references = references(command, authorization);
        return service.update(quoteId, expectedVersion, references.values(), calendar.today(), references.customer(),
            references.items());
    }

    public Quote changeStatus(long companyId, UUID quoteId, long expectedVersion, boolean rejected, String authorization) {
        requireCreate(companyId, authorization);
        return service.changeStatus(companyId, quoteId, expectedVersion, rejected);
    }

    /**
     * No vuelve a consultar el cliente ni el catálogo: el borrador se puede corregir, y emitirlo comprueba que sigan
     * activos y que haya existencias.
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

    /** @param values la cotización con el precio del catálogo en cada línea */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> items, QuoteCommand values) {}

    private References references(QuoteCommand values, String authorization) {
        var errors = new ValidationErrors();
        var customer = lookups.customer(values.companyId(), values.customerId(), authorization, errors);
        var items = lookups.items(values.companyId(), values.lines(), authorization, errors);
        if (values.validUntil().isBefore(calendar.today())) errors.reject("validUntil", PAST_DATE);
        SaleReferences.throwIfInvalid(errors);

        // Como en la factura: el precio no lo decide quien cotiza; para rebajar está el descuento.
        var priced = values.withLines(InvoiceLineCommand.withUnitPrices(values.lines(), SaleReferences.prices(items)));
        QuotePolicy.validate(priced, errors);
        SaleReferences.throwIfInvalid(errors);
        return new References(customer.orElseThrow(), items, priced);
    }
}
