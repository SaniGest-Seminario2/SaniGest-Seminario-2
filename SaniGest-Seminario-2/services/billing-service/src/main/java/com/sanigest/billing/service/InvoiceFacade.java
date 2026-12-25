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
import java.util.ArrayList;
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

    static final String CUSTOMER_NOT_FOUND = "El cliente no existe en la empresa";
    static final String CUSTOMER_INACTIVE = "El cliente está inactivo";
    static final String TAX_ID_REQUIRED = "El crédito fiscal exige que el cliente tenga RNC o cédula";
    static final String PRODUCT_NOT_FOUND = "El producto no existe en la empresa";
    static final String PRODUCT_TYPE = "Debe ser un producto o un servicio";
    static final String PRODUCT_INACTIVE = "El producto está inactivo";
    static final String INSUFFICIENT_STOCK = "Existencias insuficientes: disponibles ";
    static final String FUTURE_DATE = "No puede ser posterior a hoy";
    static final String DUPLICATE_SUBMISSION = "La factura ya se está registrando; recargue el listado";

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final CustomerLookupClient customers;
    private final CatalogProductClient products;
    private final InvoiceSenderClient senders;
    private final InvoiceService service;
    private final BusinessCalendar calendar;
    private final ElectronicInvoicing electronic;

    public InvoiceFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, InvoiceSenderClient senders,
            InvoiceService service, BusinessCalendar calendar, ElectronicInvoicing electronic) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.customers = customers;
        this.products = products;
        this.senders = senders;
        this.service = service;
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
        var references = references(values, terms.closedMonths(), authorization);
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
        var terms = permissions.requirePermissionAndInvoiceLimit(values.companyId(),
            BillingPermission.INVOICES_CREATE.name(), authorization);
        var current = service.get(values.companyId(), command.invoiceId());
        if (current.getStatus() != InvoiceStatus.DRAFT) {
            throw InvoiceService.alreadyIssued();
        }
        var references = references(values, terms.closedMonths(), authorization);
        var sender = sender(values, authorization);
        var mailing = mailing(sender, references.customer());
        var priced = new UpdateInvoiceCommand(command.invoiceId(), command.expectedVersion(), references.values(),
            terms.invoicesPerMonth(), issuer(sender));
        return withReservedStock(command.invoiceId(), references, authorization,
            () -> service.update(priced, references.customer(), references.products(), mailing),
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
            .orElseThrow(() -> new ServiceException(ErrorCode.INVALID_ARGUMENT, "customerId: " + CUSTOMER_NOT_FOUND));
        if (invoice.getReceiptType().requiresCustomerTaxId() && customer.taxId() == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "receiptType: " + TAX_ID_REQUIRED);
        }
        return service.resend(companyId, invoiceId, customer);
    }

    /**
     * Datos de la empresa para emitir: nombre, RNC, modalidad de facturación y envío por correo; {@code null} en un
     * borrador. Si Company Service falla, la emisión falla (fail-closed) en lugar de usar un NCF equivocado u
     * omitir el correo.
     */
    private InvoiceSender sender(InvoiceCommand values, String authorization) {
        return values.status() == InvoiceStatus.ISSUED ? senders.get(values.companyId(), authorization) : null;
    }

    /** Correo de la factura: si el cliente tiene correo y la empresa lo activó. */
    private static InvoiceMailing mailing(InvoiceSender sender, InvoiceCustomer customer) {
        return sender != null && customer.email() != null && sender.emailOnIssue()
            ? new InvoiceMailing(customer.email(), sender) : null;
    }

    private InvoiceIssuer issuer(InvoiceSender sender) {
        return sender == null ? null : new InvoiceIssuer(sender.companyName(), sender.taxId(),
            electronic.available() && sender.electronicInvoicing());
    }

    /** @param values los campos de la factura con el precio unitario del catálogo en cada línea */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> products, InvoiceCommand values) {}

    /**
     * Cliente y productos de la factura, comprobados en sus servicios. Todos los errores se informan juntos: el cliente
     * en {@code customerId} o {@code receiptType}, cada producto en las líneas que lo usan.
     */
    private References references(InvoiceCommand values, ClosedMonths closedMonths, String authorization) {
        var errors = new ValidationErrors();
        var customer = customers.find(values.companyId(), values.customerId(), authorization);
        if (customer.isEmpty()) {
            errors.reject("customerId", CUSTOMER_NOT_FOUND);
        } else if (!customer.get().active()) {
            errors.reject("customerId", CUSTOMER_INACTIVE);
        } else if (values.receiptType().requiresCustomerTaxId() && customer.get().taxId() == null) {
            errors.reject("receiptType", TAX_ID_REQUIRED);
        }

        var lineIndexes = new LinkedHashMap<UUID, List<Integer>>();
        for (int i = 0; i < values.lines().size(); i++) {
            lineIndexes.computeIfAbsent(values.lines().get(i).productId(), id -> new ArrayList<>()).add(i);
        }
        var items = new LinkedHashMap<UUID, CatalogItem>();
        lineIndexes.forEach((productId, indexes) -> {
            var item = products.find(values.companyId(), productId, authorization);
            String problem = item.isEmpty() ? PRODUCT_NOT_FOUND
                : item.get().type() == null ? PRODUCT_TYPE
                : !item.get().active() ? PRODUCT_INACTIVE
                : null;
            if (problem == null) {
                items.put(productId, item.get());
            } else {
                indexes.forEach(i -> errors.reject("lines[" + i + "].productId", problem));
            }
        });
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
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        var priced = withCatalogPrices(values, items);
        return new References(customer.get(), items, priced);
    }

    /**
     * El precio unitario de cada línea es el del catálogo, no el que envía el cliente: quien factura no puede cambiarlo
     * (para rebajar está el descuento por línea). Con los precios del catálogo se vuelven a comprobar los máximos.
     */
    private static InvoiceCommand withCatalogPrices(InvoiceCommand values, Map<UUID, CatalogItem> items) {
        var prices = new LinkedHashMap<UUID, BigDecimal>();
        items.forEach((id, item) -> {
            if (item.price() == null) {
                throw new ServiceException(ErrorCode.INTERNAL, "No se pudo obtener el precio del artículo en el catálogo");
            }
            prices.put(id, item.price());
        });
        var priced = values.withUnitPrices(prices);
        var errors = new ValidationErrors();
        InvoicePolicy.validate(priced, errors);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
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
