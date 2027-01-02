package com.sanigest.billing.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CompanyPermissionClient.Grant;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.client.provider.ElectronicInvoicing;
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceIssuer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.integration.StockDemand;
import com.sanigest.billing.dtos.page.InvoicePage;
import com.sanigest.billing.dtos.query.InvoiceQuery;
import com.sanigest.billing.dtos.summary.InvoiceUsage;
import com.sanigest.billing.dtos.view.StockShortage;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.embeddable.InvoiceLine;
import com.sanigest.billing.enums.permission.BillingPermission;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.InvoiceErrors;
import com.sanigest.billing.exceptions.SaleReferenceErrors;
import com.sanigest.billing.messaging.outbox.InvoiceStockOutbox;
import com.sanigest.billing.policy.InvoicePolicy;
import com.sanigest.billing.policy.ManualPricePolicy;
import com.sanigest.billing.service.InvoiceService;
import com.sanigest.billing.service.QuoteService;
import com.sanigest.billing.utils.resolver.SaleReferenceResolver;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;
import com.sanigest.validation.format.UnitQuantity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.function.Function;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Orchestrates the invoice use cases: actor identity (User Service), authorization (Company Service), customer
 * (Customer Service) and products (Catalog Service) <b>outside</b> the transaction, and then delegates to
 * {@link InvoiceService}.
 * <p>
 * <b>Permissions</b>: reading {@code INVOICES_READ}; creating and editing drafts {@code INVOICES_CREATE} (there is no
 * {@code INVOICES_UPDATE}), plus {@code PRICES_OVERRIDE} to set a price by hand. The customer and the products are read with the user's JWT, so their
 * {@code CUSTOMERS_READ} and {@code PRODUCTS_READ} are also required. The remote authorization is not atomic with the
 * write (same as in purchases).
 */
@Component
public class InvoiceFacade {

    private static final Logger log = LoggerFactory.getLogger(InvoiceFacade.class);

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CustomerLookupClient customers;
    private final CatalogProductClient products;
    private final SaleReferenceResolver referenceResolver;
    private final InvoiceSenderClient senders;
    private final InvoiceService service;
    private final QuoteService quotes;
    private final BusinessCalendar calendar;
    private final ElectronicInvoicing electronic;

    public InvoiceFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, InvoiceSenderClient senders,
            InvoiceService service, QuoteService quotes, BusinessCalendar calendar, ElectronicInvoicing electronic) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.customers = customers;
        this.products = products;
        this.referenceResolver = new SaleReferenceResolver(customers, products);
        this.senders = senders;
        this.service = service;
        this.quotes = quotes;
        this.calendar = calendar;
        this.electronic = electronic;
    }

    /**
     * Creation. An already used idempotency key returns the existing invoice without querying the customer or the
     * catalog again, nor spending another NCF. If two submissions with the same key compete, the second one returns
     * the first one's.
     */
    public Invoice create(CreateInvoiceCommand command, String authorization) {
        var values = command.values();
        var actor = currentUser.resolve(authorization);
        var terms = permissions.requireGrant(values.companyId(),
            BillingPermission.INVOICES_CREATE.name(), authorization);
        var existing = service.findByIdempotencyKey(values.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        var references = resolveReferences(values, terms, Map.of(), List.of(), authorization);
        var sender = findSender(values, authorization);
        var mailing = planMailing(sender, references.customer());
        var priced = new CreateInvoiceCommand(references.values(), command.idempotencyKey(), terms.invoicesPerMonth(),
            toIssuer(sender), terms.allowNegativeStock());
        try {
            return withReservedStock(command.invoiceId(), references, authorization,
                () -> service.create(priced, references.customer(), references.products(), actor.userId(), mailing),
                () -> service.findByIdempotencyKey(values.companyId(), command.idempotencyKey()));
        } catch (DuplicateIdempotencyKeyException exception) {
            return service.findByIdempotencyKey(values.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, InvoiceErrors.DUPLICATE_SUBMISSION));
        }
    }

    /**
     * List with the filter's totals. The totals are the company's sales: they also require {@code SALES_READ} (without it the
     * list comes without totals, it is not rejected). It does not resolve the actor: {@code CheckPermissions} already evaluates
     * their membership and reading records no authorship.
     */
    public <T> InvoicePage<T> list(InvoiceQuery query, String authorization, Function<Invoice, T> mapper) {
        String read = BillingPermission.INVOICES_READ.name();
        String sales = BillingPermission.SALES_READ.name();
        var granted = permissions.grantedPermissions(query.companyId(), Set.of(read, sales), authorization);
        CompanyPermissionClient.require(granted, read);
        return service.list(query, granted.contains(sales), mapper);
    }

    public Invoice get(long companyId, UUID invoiceId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_READ.name(), authorization);
        return service.get(companyId, invoiceId);
    }

    /**
     * What the customer's price lists say, to show it before saving. Only the items that have a price in some of them.
     *
     * @param date       of the document
     * @param quantities of each item in the whole document, in its own unit
     */
    public Map<UUID, SalePrice> findListPrices(long companyId, UUID customerId, LocalDate date, Map<UUID, BigDecimal> quantities,
            String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_CREATE.name(), authorization);
        var errors = new ValidationErrors();
        var customer = referenceResolver.findCustomer(companyId, customerId, authorization, errors);
        SaleReferenceResolver.throwIfInvalid(errors);
        return products.findListPrices(companyId, customer.orElseThrow(), date, quantities, authorization);
    }

    /** Plan usage. It requires {@code SALES_READ}: how many invoices the company issues is sales data. */
    public InvoiceUsage getUsage(long companyId, String authorization) {
        var terms = permissions.requireGrant(companyId, BillingPermission.SALES_READ.name(), authorization);
        return new InvoiceUsage(service.issuedThisMonth(companyId), terms.invoicesPerMonth());
    }

    /**
     * Edit of a draft (also to issue it). An issued invoice is rejected before querying the customer and the catalog;
     * {@link InvoiceService#update} checks it again with the row locked.
     */
    public Invoice update(UpdateInvoiceCommand command, String authorization) {
        var values = command.values();
        var actor = currentUser.resolve(authorization);
        var terms = permissions.requireGrant(values.companyId(),
            BillingPermission.INVOICES_CREATE.name(), authorization);
        var current = service.get(values.companyId(), command.invoiceId());
        if (current.getStatus() != InvoiceStatus.DRAFT) {
            throw InvoiceErrors.alreadyIssued();
        }
        var references = resolveReferences(values, terms, agreedPrices(values.companyId(), current),
            current.getLines(), authorization);
        var sender = findSender(values, authorization);
        var mailing = planMailing(sender, references.customer());
        var priced = new UpdateInvoiceCommand(command.invoiceId(), command.expectedVersion(), references.values(),
            terms.invoicesPerMonth(), toIssuer(sender), terms.allowNegativeStock());
        return withReservedStock(command.invoiceId(), references, authorization,
            () -> service.update(priced, references.customer(), references.products(), actor.userId(), mailing),
            () -> Optional.of(service.get(values.companyId(), command.invoiceId())));
    }

    /**
     * Sets aside in Catalog Service the stock of an invoice being issued, right before writing it: two simultaneous
     * issues cannot sell the same units. If the write fails, it returns them.
     */
    private Invoice withReservedStock(UUID invoiceId, References references, String authorization,
            Supplier<Invoice> write, Supplier<Optional<Invoice>> current) {
        var values = references.values();
        var demand = stockDemand(values, references.products());
        if (demand.isEmpty()) {
            return write.get();
        }
        UUID reservationId = InvoiceStockOutbox.reservationId(invoiceId);
        try {
            var shortages = products.reserve(values.companyId(), reservationId, values.warehouseId(), demand,
                authorization);
            if (!shortages.isEmpty()) {
                var errors = new ValidationErrors();
                rejectInsufficientStock(values, shortages, errors);
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
            }
            return write.get();
        } catch (RuntimeException exception) {
            release(values.companyId(), reservationId, authorization, current);
            throw exception;
        }
    }

    /**
     * It does not release if the invoice turns out to be issued: another simultaneous submission issued it and the
     * reservation, which they share, belongs to it. If it cannot be released, the reservation expires on its own; the
     * error the user sees is always the original one.
     */
    private void release(long companyId, UUID reservationId, String authorization, Supplier<Optional<Invoice>> current) {
        try {
            if (current.get().filter(invoice -> invoice.getStatus() == InvoiceStatus.ISSUED).isEmpty()) {
                products.release(companyId, reservationId, authorization);
            }
        } catch (RuntimeException exception) {
            log.warn("Could not release the stock reservation {}: {}", reservationId, exception.getMessage());
        }
    }

    /** Quantity sold of each product that tracks stock, adding up its lines. Empty in a draft. */
    private static Map<UUID, StockDemand> stockDemand(InvoiceCommand values, Map<UUID, CatalogItem> items) {
        var demand = new LinkedHashMap<UUID, StockDemand>();
        if (values.status() == InvoiceStatus.ISSUED) {
            values.lines().forEach(line -> {
                var item = items.get(line.productId());
                if (item != null && item.type() == ProductType.PRODUCT && item.stock() != null) {
                    demand.merge(line.productId(), StockDemand.of(line), StockDemand::plus);
                }
            });
        }
        return demand;
    }

    /**
     * Resends a rejected electronic invoice to the DGII. It reads the customer again: correcting their RNC is the usual
     * way to resolve the rejection. It has its own permission because it can also be done with an expired subscription.
     */
    public Invoice resend(long companyId, UUID invoiceId, String authorization) {
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(companyId, BillingPermission.INVOICES_RESEND.name(), authorization);
        var invoice = service.get(companyId, invoiceId);
        var customer = customers.find(companyId, invoice.getCustomerId(), authorization)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, "customerId: " + SaleReferenceErrors.CUSTOMER_NOT_FOUND));
        if (invoice.getReceiptType().requiresCustomerTaxId() && customer.taxId() == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "receiptType: " + InvoiceErrors.TAX_ID_REQUIRED);
        }
        return service.resend(companyId, invoiceId, customer, actor.userId());
    }

    /**
     * Company data for issuing: name, RNC, invoicing mode and sending by email; {@code null} in a draft. If Company
     * Service fails, the issue fails (fail-closed) instead of using a wrong NCF or skipping the email.
     *
     * @throws ServiceException INVALID_ARGUMENT if the company does not issue that receipt
     */
    private InvoiceSender findSender(InvoiceCommand values, String authorization) {
        if (values.status() != InvoiceStatus.ISSUED) return null;
        var sender = senders.get(values.companyId(), authorization);
        if (sender != null && !sender.issues(values.receiptType())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "receiptType: " + InvoiceErrors.RECEIPT_NOT_ENABLED);
        }
        return sender;
    }

    /** The invoice's email: if the customer has an email address and the company turned it on. */
    private static InvoiceMailing planMailing(InvoiceSender sender, InvoiceCustomer customer) {
        return sender != null && customer.email() != null && sender.emailOnIssue()
            ? new InvoiceMailing(customer.email(), sender) : null;
    }

    private InvoiceIssuer toIssuer(InvoiceSender sender) {
        return sender == null ? null : sender.issuer(electronic.available());
    }

    /**
     * Prices that are honored even if the catalog changed: the quote's, or those a recurring draft already has (the
     * template may have changed later). The other products use the customer's in the catalog.
     */
    private Map<UUID, SalePrice> agreedPrices(long companyId, Invoice draft) {
        if (draft.getQuoteId() != null) return quotes.getQuotedPrices(companyId, draft.getQuoteId());
        return draft.getRecurringInvoiceId() == null ? Map.of() : InvoiceLine.prices(draft.getLines());
    }

    /** @param values the invoice's fields with the catalog's unit price, or the agreed one, on each line */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> products, InvoiceCommand values) {}

    /**
     * Customer and products of the invoice, checked in their services. All the errors are reported together: the
     * customer in {@code customerId} or {@code receiptType}, each product on the lines that use it.
     *
     * @param saved lines of the draft being edited; empty in a new invoice
     */
    private References resolveReferences(InvoiceCommand requested, Grant terms, Map<UUID, SalePrice> agreed,
            List<InvoiceLine> saved, String authorization) {
        if (ManualPricePolicy.setsPrices(requested.lines(), saved)) {
            permissions.requirePermission(requested.companyId(), BillingPermission.PRICES_OVERRIDE.name(), authorization);
        }
        var errors = new ValidationErrors();
        var customer = referenceResolver.findCustomer(requested.companyId(), requested.customerId(), authorization, errors);
        if (customer.isPresent() && requested.receiptType().requiresCustomerTaxId() && customer.get().taxId() == null) {
            errors.reject("receiptType", InvoiceErrors.TAX_ID_REQUIRED);
        }
        var items = referenceResolver.findItems(requested.companyId(), requested.lines(), authorization, errors);
        var values = requested.withLines(SaleReferenceResolver.withUnits(requested.lines(), items, errors));
        var serials = new HashSet<String>();
        for (int i = 0; i < values.lines().size(); i++) {
            var line = values.lines().get(i);
            var item = items.get(line.productId());
            if (item == null) continue;
            if (line.lot() != null && !item.byLot()) errors.reject("lines[" + i + "].lot", InvoiceErrors.LOT_NOT_TRACKED);
            if (!item.serialized()) {
                if (!line.serials().isEmpty()) errors.reject("lines[" + i + "].serials", InvoiceErrors.SERIAL_NOT_TRACKED);
                continue;
            }
            // The product may be on several lines. A draft can still lack them.
            for (String serial : line.serials()) {
                if (!serials.add(line.productId() + serial)) errors.reject("lines[" + i + "].serials", "serialRepeated(serial=" + serial + ")");
            }
            if (values.status() == InvoiceStatus.ISSUED) {
                SerialNumbers.requireOnePerUnit(line.ownUnitQuantity(), line.serials(), "lines[" + i + "].", errors);
            }
        }
        if (values.status() == InvoiceStatus.ISSUED) {
            // The NCF is assigned when issuing: it cannot have a future date or one in a closed month. A draft can be saved
            // with any date.
            if (values.issueDate().isAfter(calendar.today())) errors.reject("issueDate", InvoiceErrors.FUTURE_DATE);
            var closedMonths = terms.closedMonths();
            if (closedMonths.includes(values.issueDate())) errors.reject("issueDate", closedMonths.message());
            // Early notice, together with the other errors. The reservation (withReservedStock) is what decides.
            var shortages = new ArrayList<StockShortage>();
            stockDemand(values, items).forEach((productId, demand) -> {
                var item = items.get(productId);
                if ((!terms.allowNegativeStock() || item.byLot() || item.serialized()) && demand.quantity().compareTo(item.stock()) > 0) {
                    shortages.add(new StockShortage(productId, null, item.stock().max(BigDecimal.ZERO), false));
                }
            });
            rejectInsufficientStock(values, shortages, errors);
        }
        SaleReferenceResolver.throwIfInvalid(errors);
        var prices = referenceResolver.findPrices(values.companyId(), customer.get(), values.issueDate(), values.lines(), items,
            authorization);
        prices.putAll(agreed);
        var priced = withPrices(values, prices);
        return new References(customer.get(), items, withWarehouse(priced, items, authorization));
    }

    /**
     * An invoice that takes goods out stores the warehouse, also when it is the default one: that can change, and a
     * credit note returns them to where they left from.
     */
    private InvoiceCommand withWarehouse(InvoiceCommand values, Map<UUID, CatalogItem> items, String authorization) {
        if (values.warehouseId() == null && stockDemand(values, items).isEmpty()) return values;
        return values.withWarehouse(products.requireWarehouse(values.companyId(), values.warehouseId(), authorization));
    }

    /**
     * Each line's unit price is the customer's in the catalog or the agreed one, not the one the client sends, unless it was set by hand.
     * The maximums are checked again with those prices.
     */
    private static InvoiceCommand withPrices(InvoiceCommand values, Map<UUID, SalePrice> prices) {
        var priced = values.withUnitPrices(prices);
        var errors = new ValidationErrors();
        InvoicePolicy.validate(priced, errors);
        SaleReferenceResolver.throwIfInvalid(errors);
        return priced;
    }

    /** The error goes on all the lines of the product, or of the lot or the serial number, that falls short. */
    private static void rejectInsufficientStock(InvoiceCommand values, List<StockShortage> shortages,
            ValidationErrors errors) {
        for (int i = 0; i < values.lines().size(); i++) {
            var line = values.lines().get(i);
            var shortage = shortages.stream().filter(stockShortage -> stockShortage.concerns(line)).findFirst();
            if (shortage.isEmpty()) continue;
            if (shortage.get().expired()) {
                errors.reject("lines[" + i + "].lot", InvoiceErrors.LOT_EXPIRED);
            } else if (shortage.get().ofSerial(line)) {
                errors.reject("lines[" + i + "].serials", "serialNotAvailable(serial=" + shortage.get().lot() + ")");
            } else {
                errors.reject("lines[" + i + "].quantity",
                    InvoiceErrors.INSUFFICIENT_STOCK.formatted(UnitQuantity.fromOwnUnit(shortage.get().available(), line.unitFactor())
                        .stripTrailingZeros().toPlainString()));
            }
        }
    }
}
