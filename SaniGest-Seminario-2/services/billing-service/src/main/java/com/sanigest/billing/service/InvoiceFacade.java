package com.sanigest.billing.service;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.config.ElectronicInvoicing;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceIssuer;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoiceSender;
import com.sanigest.billing.dtos.InvoicePage;
import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.InvoiceUsage;
import com.sanigest.billing.dtos.UpdateInvoiceCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.entity.InvoiceLine;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.billing.policy.InvoicePolicy;
import com.sanigest.billing.messaging.InvoiceStockOutbox;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.ClosedMonths;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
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
 * Orquesta los casos de uso de facturas: identidad del actor (User Service), autorización (Company Service), cliente
 * (Customer Service) y productos (Catalog Service) <b>fuera</b> de la transacción, y después delega en
 * {@link InvoiceService}.
 * <p>
 * <b>Permisos</b>: lectura {@code INVOICES_READ}; alta y edición de borradores {@code INVOICES_CREATE} (no existe
 * {@code INVOICES_UPDATE}). El cliente y los productos se leen con el JWT del usuario, así que además se exigen sus
 * {@code CUSTOMERS_READ} y {@code PRODUCTS_READ}. La autorización remota no es atómica con la escritura (igual que en
 * compras).
 */
@Component
public class InvoiceFacade {

    private static final Logger log = LoggerFactory.getLogger(InvoiceFacade.class);

    static final String TAX_ID_REQUIRED = "Este comprobante exige que el cliente tenga RNC o cédula";
    static final String RECEIPT_NOT_ENABLED = "Tu empresa no emite este comprobante. Se activa en Configuración, Fiscal";
    static final String INSUFFICIENT_STOCK = "Existencias insuficientes: disponibles ";
    static final String FUTURE_DATE = "No puede ser posterior a hoy";
    static final String DUPLICATE_SUBMISSION = "La factura ya se está registrando; recarga el listado";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CustomerLookupClient customers;
    private final CatalogProductClient products;
    private final SaleReferences lookups;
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
        this.lookups = new SaleReferences(customers, products);
        this.senders = senders;
        this.service = service;
        this.quotes = quotes;
        this.calendar = calendar;
        this.electronic = electronic;
    }

    /**
     * Alta. Una clave de idempotencia ya usada devuelve la factura existente sin volver a consultar el cliente ni el
     * catálogo, ni gastar otro NCF. Si dos envíos con la misma clave compiten, el segundo devuelve el del primero.
     */
    public Invoice create(CreateInvoiceCommand command, String authorization) {
        var values = command.values();
        var actor = currentUser.resolve(authorization);
        var terms = permissions.requirePermissionAndInvoiceLimit(values.companyId(),
            BillingPermission.INVOICES_CREATE.name(), authorization);
        var existing = service.findByIdempotencyKey(values.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        var references = references(values, terms.closedMonths(), Map.of(), authorization);
        var sender = sender(values, authorization);
        var mailing = mailing(sender, references.customer());
        var priced = new CreateInvoiceCommand(references.values(), command.idempotencyKey(), terms.invoicesPerMonth(),
            issuer(sender));
        try {
            return withReservedStock(command.invoiceId(), references, authorization,
                () -> service.create(priced, references.customer(), references.products(), actor.userId(), mailing),
                () -> service.findByIdempotencyKey(values.companyId(), command.idempotencyKey()));
        } catch (DuplicateIdempotencyKeyException e) {
            return service.findByIdempotencyKey(values.companyId(), command.idempotencyKey())
                .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, DUPLICATE_SUBMISSION));
        }
    }

    /**
     * Listado con los totales del filtro. Los totales son las ventas de la empresa: exigen además {@code SALES_READ} (sin
     * él el listado llega sin totales, no se rechaza). No resuelve el actor: {@code CheckPermissions} ya evalúa su membresía y la
     * lectura no registra autoría.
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

    /** Consumo del plan. Exige {@code SALES_READ}: cuántas facturas emite la empresa es un dato de ventas. */
    public InvoiceUsage usage(long companyId, String authorization) {
        var terms = permissions.requirePermissionAndInvoiceLimit(companyId, BillingPermission.SALES_READ.name(), authorization);
        return new InvoiceUsage(service.issuedThisMonth(companyId), terms.invoicesPerMonth());
    }

    /**
     * Edición de un borrador (también para emitirlo). Una factura emitida se rechaza antes de consultar el cliente y el
     * catálogo; {@link InvoiceService#update} lo vuelve a comprobar con la fila bloqueada.
     */
    public Invoice update(UpdateInvoiceCommand command, String authorization) {
        var values = command.values();
        var actor = currentUser.resolve(authorization);
        var terms = permissions.requirePermissionAndInvoiceLimit(values.companyId(),
            BillingPermission.INVOICES_CREATE.name(), authorization);
        var current = service.get(values.companyId(), command.invoiceId());
        if (current.getStatus() != InvoiceStatus.DRAFT) {
            throw InvoiceService.alreadyIssued();
        }
        var references = references(values, terms.closedMonths(), agreedPrices(values.companyId(), current),
            authorization);
        var sender = sender(values, authorization);
        var mailing = mailing(sender, references.customer());
        var priced = new UpdateInvoiceCommand(command.invoiceId(), command.expectedVersion(), references.values(),
            terms.invoicesPerMonth(), issuer(sender));
        return withReservedStock(command.invoiceId(), references, authorization,
            () -> service.update(priced, references.customer(), references.products(), actor.userId(), mailing),
            () -> Optional.of(service.get(values.companyId(), command.invoiceId())));
    }

    /**
     * Aparta en Catalog Service las existencias de una factura que se emite, justo antes de escribirla: dos emisiones
     * simultáneas no pueden vender las mismas unidades. Si la escritura falla, las devuelve.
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
            var shortages = products.reserve(values.companyId(), reservationId, demand, authorization);
            if (!shortages.isEmpty()) {
                var errors = new ValidationErrors();
                rejectInsufficientStock(values, shortages, errors);
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
            }
            return write.get();
        } catch (RuntimeException e) {
            release(values.companyId(), reservationId, authorization, current);
            throw e;
        }
    }

    /**
     * No libera si la factura consta emitida: otro envío simultáneo la emitió y la reserva, que comparten, es suya. Si
     * no se puede liberar, la reserva caduca sola; el error que ve el usuario es siempre el original.
     */
    private void release(long companyId, UUID reservationId, String authorization, Supplier<Optional<Invoice>> current) {
        try {
            if (current.get().filter(i -> i.getStatus() == InvoiceStatus.ISSUED).isEmpty()) {
                products.release(companyId, reservationId, authorization);
            }
        } catch (RuntimeException e) {
            log.warn("No se pudo liberar la reserva de existencias {}: {}", reservationId, e.getMessage());
        }
    }

    /** Cantidad que se vende de cada producto que controla existencias, sumando sus líneas. Vacío en un borrador. */
    private static Map<UUID, BigDecimal> stockDemand(InvoiceCommand values, Map<UUID, CatalogItem> items) {
        var demand = new LinkedHashMap<UUID, BigDecimal>();
        if (values.status() == InvoiceStatus.ISSUED) {
            values.lines().forEach(line -> {
                var item = items.get(line.productId());
                if (item != null && item.type() == ProductType.PRODUCT && item.stock() != null) {
                    demand.merge(line.productId(), line.quantity(), BigDecimal::add);
                }
            });
        }
        return demand;
    }

    /**
     * Reenvía a la DGII una factura electrónica rechazada. Vuelve a leer el cliente: corregir su RNC es la forma habitual
     * de resolver el rechazo. Con permiso propio porque también se puede con la suscripción vencida.
     */
    public Invoice resend(long companyId, UUID invoiceId, String authorization) {
        permissions.requirePermission(companyId, BillingPermission.INVOICES_RESEND.name(), authorization);
        var invoice = service.get(companyId, invoiceId);
        var customer = customers.find(companyId, invoice.getCustomerId(), authorization)
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, "customerId: " + SaleReferences.CUSTOMER_NOT_FOUND));
        if (invoice.getReceiptType().requiresCustomerTaxId() && customer.taxId() == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "receiptType: " + TAX_ID_REQUIRED);
        }
        return service.resend(companyId, invoiceId, customer);
    }

    /**
     * Datos de la empresa para emitir: nombre, RNC, modalidad de facturación y envío por correo; {@code null} en un
     * borrador. Si Company Service falla, la emisión falla (fail-closed) en lugar de usar un NCF equivocado u
     * omitir el correo.
     *
     * @throws ServiceException INVALID_ARGUMENT si la empresa no emite ese comprobante
     */
    private InvoiceSender sender(InvoiceCommand values, String authorization) {
        if (values.status() != InvoiceStatus.ISSUED) return null;
        var sender = senders.get(values.companyId(), authorization);
        if (sender != null && !sender.issues(values.receiptType())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "receiptType: " + RECEIPT_NOT_ENABLED);
        }
        return sender;
    }

    /** Correo de la factura: si el cliente tiene correo y la empresa lo activó. */
    private static InvoiceMailing mailing(InvoiceSender sender, InvoiceCustomer customer) {
        return sender != null && customer.email() != null && sender.emailOnIssue()
            ? new InvoiceMailing(customer.email(), sender) : null;
    }

    private InvoiceIssuer issuer(InvoiceSender sender) {
        return sender == null ? null : sender.issuer(electronic.available());
    }

    /**
     * Precios que se respetan aunque el catálogo haya cambiado: los de la cotización, o los que ya tiene un borrador
     * recurrente (la plantilla pudo cambiar después). Los demás productos usan el del catálogo.
     */
    private Map<UUID, BigDecimal> agreedPrices(long companyId, Invoice draft) {
        if (draft.getQuoteId() != null) return quotes.prices(companyId, draft.getQuoteId());
        return draft.getRecurringInvoiceId() == null ? Map.of() : InvoiceLine.prices(draft.getLines());
    }

    /** @param values los campos de la factura con el precio unitario del catálogo, o el acordado, en cada línea */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> products, InvoiceCommand values) {}

    /**
     * Cliente y productos de la factura, comprobados en sus servicios. Todos los errores se informan juntos: el cliente
     * en {@code customerId} o {@code receiptType}, cada producto en las líneas que lo usan.
     */
    private References references(InvoiceCommand values, ClosedMonths closedMonths, Map<UUID, BigDecimal> agreed,
            String authorization) {
        var errors = new ValidationErrors();
        var customer = lookups.customer(values.companyId(), values.customerId(), authorization, errors);
        if (customer.isPresent() && values.receiptType().requiresCustomerTaxId() && customer.get().taxId() == null) {
            errors.reject("receiptType", TAX_ID_REQUIRED);
        }
        var items = lookups.items(values.companyId(), values.lines(), authorization, errors);
        if (values.status() == InvoiceStatus.ISSUED) {
            // El NCF se asigna al emitir: no puede llevar una fecha futura ni de un mes cerrado. Un borrador puede guardarse
            // con cualquiera.
            if (values.issueDate().isAfter(calendar.today())) errors.reject("issueDate", FUTURE_DATE);
            if (closedMonths.includes(values.issueDate())) errors.reject("issueDate", closedMonths.message());
            // Aviso temprano, junto a los demás errores. Quien decide es la reserva (withReservedStock).
            var shortages = new LinkedHashMap<UUID, BigDecimal>();
            stockDemand(values, items).forEach((productId, requested) -> {
                var stock = items.get(productId).stock();
                if (requested.compareTo(stock) > 0) shortages.put(productId, stock);
            });
            rejectInsufficientStock(values, shortages, errors);
        }
        SaleReferences.throwIfInvalid(errors);
        var prices = SaleReferences.prices(items);
        prices.putAll(agreed);
        var priced = withPrices(values, prices);
        return new References(customer.get(), items, priced);
    }

    /**
     * El precio unitario de cada línea es el del catálogo o el acordado, no el que envía el cliente: quien factura no puede
     * cambiarlo (para rebajar está el descuento por línea). Con esos precios se vuelven a comprobar los máximos.
     */
    private static InvoiceCommand withPrices(InvoiceCommand values, Map<UUID, BigDecimal> prices) {
        var priced = values.withUnitPrices(prices);
        var errors = new ValidationErrors();
        InvoicePolicy.validate(priced, errors);
        SaleReferences.throwIfInvalid(errors);
        return priced;
    }

    /** @param shortages lo disponible de cada producto que no alcanza; el error va en todas sus líneas */
    private static void rejectInsufficientStock(InvoiceCommand values, Map<UUID, BigDecimal> shortages,
            ValidationErrors errors) {
        for (int i = 0; i < values.lines().size(); i++) {
            var available = shortages.get(values.lines().get(i).productId());
            if (available != null) {
                errors.reject("lines[" + i + "].quantity",
                    INSUFFICIENT_STOCK + available.stripTrailingZeros().toPlainString());
            }
        }
    }
}
