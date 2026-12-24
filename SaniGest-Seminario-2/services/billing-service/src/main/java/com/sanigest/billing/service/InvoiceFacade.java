package com.sanigest.billing.service;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.CreateInvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCommand;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoicePage;
import com.sanigest.billing.dtos.InvoiceQuery;
import com.sanigest.billing.dtos.UpdateInvoiceCommand;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.BillingPermission;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.billing.policy.InvoicePolicy;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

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

    public InvoiceFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            CustomerLookupClient customers, CatalogProductClient products, InvoiceSenderClient senders,
            InvoiceService service, BusinessCalendar calendar) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.customers = customers;
        this.products = products;
        this.senders = senders;
        this.service = service;
        this.calendar = calendar;
    }

    /**
     * Alta. Una clave de idempotencia ya usada devuelve la factura existente sin volver a consultar el cliente ni el
     * catálogo, ni gastar otro NCF. Si dos envíos con la misma clave compiten, el segundo devuelve el del primero.
     */
    public Invoice create(CreateInvoiceCommand command, String authorization) {
        var values = command.values();
        var actor = currentUser.resolve(authorization);
        permissions.requirePermission(values.companyId(), BillingPermission.INVOICES_CREATE.name(), authorization);
        var existing = service.findByIdempotencyKey(values.companyId(), command.idempotencyKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        var references = references(values, authorization);
        var priced = new CreateInvoiceCommand(references.values(), command.idempotencyKey());
        try {
            return service.create(priced, references.customer(), references.products(), actor.userId(),
                mailing(values, references.customer(), authorization));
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

    /**
     * Edición de un borrador (también para emitirlo). Una factura emitida se rechaza antes de consultar el cliente y el
     * catálogo; {@link InvoiceService#update} lo vuelve a comprobar con la fila bloqueada.
     */
    public Invoice update(UpdateInvoiceCommand command, String authorization) {
        var values = command.values();
        permissions.requirePermission(values.companyId(), BillingPermission.INVOICES_CREATE.name(), authorization);
        var current = service.get(values.companyId(), command.invoiceId());
        if (current.getStatus() != InvoiceStatus.DRAFT) {
            throw InvoiceService.alreadyIssued();
        }
        var references = references(values, authorization);
        var priced = new UpdateInvoiceCommand(command.invoiceId(), command.expectedVersion(), references.values());
        return service.update(priced, references.customer(), references.products(),
            mailing(values, references.customer(), authorization));
    }

    /**
     * Correo de la factura al cliente: solo al emitir, si el cliente tiene correo y la empresa lo activó. La consulta a
     * Company Service se hace solo en ese caso; si falla, la emisión falla (fail-closed) en lugar de omitir el correo.
     */
    private InvoiceMailing mailing(InvoiceCommand values, InvoiceCustomer customer, String authorization) {
        if (values.status() != InvoiceStatus.ISSUED || customer.email() == null) {
            return null;
        }
        var sender = senders.get(values.companyId(), authorization);
        return sender.emailOnIssue() ? new InvoiceMailing(customer.email(), sender) : null;
    }

    /** @param values los campos de la factura con el precio unitario del catálogo en cada línea */
    private record References(InvoiceCustomer customer, Map<UUID, CatalogItem> products, InvoiceCommand values) {}

    /**
     * Cliente y productos de la factura, comprobados en sus servicios. Todos los errores se informan juntos: el cliente
     * en {@code customerId} o {@code receiptType}, cada producto en las líneas que lo usan.
     */
    private References references(InvoiceCommand values, String authorization) {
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
            // El NCF se asigna al emitir: no puede llevar una fecha futura. Un borrador sí puede prepararse para otro día.
            if (values.issueDate().isAfter(calendar.today())) errors.reject("issueDate", FUTURE_DATE);
            rejectInsufficientStock(values, lineIndexes, items, errors);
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

    /**
     * Emitir exige existencias suficientes de cada producto que las controla, sumando todas sus líneas. Los borradores
     * no se limitan: no mueven stock hasta emitirse, y entonces se comprueba de nuevo.
     * <p>
     * La comprobación usa las existencias leídas del catálogo antes de la transacción: dos emisiones simultáneas por
     * las últimas unidades pueden pasar ambas. Catalog Service deja entonces el stock en 0 y registra la sobreventa
     * ({@code processed_stock_movements.clamped_lines}); ver docs/stock-movements.md.
     */
    private static void rejectInsufficientStock(InvoiceCommand values, Map<UUID, List<Integer>> lineIndexes,
            Map<UUID, CatalogItem> items, ValidationErrors errors) {
        lineIndexes.forEach((productId, indexes) -> {
            var item = items.get(productId);
            if (item == null || item.type() != ProductType.PRODUCT || item.stock() == null) {
                return;
            }
            BigDecimal requested = indexes.stream().map(i -> values.lines().get(i).quantity())
                .reduce(BigDecimal.ZERO, BigDecimal::add);
            if (requested.compareTo(item.stock()) > 0) {
                String message = INSUFFICIENT_STOCK + item.stock().stripTrailingZeros().toPlainString();
                indexes.forEach(i -> errors.reject("lines[" + i + "].quantity", message));
            }
        });
    }
}
