package com.sanigest.billing.service;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.billing.dtos.PageResult;
import com.sanigest.billing.dtos.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.RecurringInvoiceQuery;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.policy.RecurringInvoicePolicy;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import org.springframework.stereotype.Component;

/**
 * Casos de uso de facturas recurrentes: autorización, cliente y catálogo <b>fuera</b> de la transacción, y después
 * {@link RecurringInvoiceService}. Lectura {@code INVOICES_READ}; escritura {@code INVOICES_CREATE}. Los borradores los crea
 * {@link RecurringInvoiceScheduler} sin usuario: por eso el precio se fija aquí, al guardar.
 */
@Component
public class RecurringInvoiceFacade {

    static final String DUPLICATE_SUBMISSION = "La factura recurrente ya se está registrando; recargue el listado";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final SaleReferences lookups;
    private final RecurringInvoiceService service;
    private final BusinessCalendar calendar;

    public RecurringInvoiceFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, RecurringInvoiceService service,
            BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.lookups = new SaleReferences(customers, products);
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
        var references = references(command, authorization);
        try {
            return service.create(references.values(), references.customer(), references.items(), idempotencyKey,
                actor.userId());
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(companyId, idempotencyKey)
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    public RecurringInvoice update(UUID id, long expectedVersion, RecurringInvoiceCommand command, String authorization) {
        requireCreate(command.companyId(), authorization);
        var references = references(command, authorization);
        return service.update(id, expectedVersion, references.values(), references.customer(), references.items());
    }

    public RecurringInvoice changeStatus(long companyId, UUID id, long expectedVersion, boolean paused,
            String authorization) {
        requireCreate(companyId, authorization);
        return service.changeStatus(companyId, id, expectedVersion, paused, calendar.today());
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

    /** @param values los campos con el precio del catálogo en cada línea */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> items, RecurringInvoiceCommand values) {}

    private References references(RecurringInvoiceCommand values, String authorization) {
        var errors = new ValidationErrors();
        var customer = lookups.customer(values.companyId(), values.customerId(), authorization, errors);
        var items = lookups.items(values.companyId(), values.lines(), authorization, errors);
        if (values.nextDate().isBefore(calendar.today())) errors.reject("nextDate", QuoteFacade.PAST_DATE);
        SaleReferences.throwIfInvalid(errors);

        // Como en la factura: el precio no lo decide quien factura; para rebajar está el descuento.
        var priced = values.withLines(InvoiceLineCommand.withUnitPrices(values.lines(), SaleReferences.prices(items)));
        RecurringInvoicePolicy.validate(priced, errors);
        SaleReferences.throwIfInvalid(errors);
        return new References(customer.orElseThrow(), items, priced);
    }
}
