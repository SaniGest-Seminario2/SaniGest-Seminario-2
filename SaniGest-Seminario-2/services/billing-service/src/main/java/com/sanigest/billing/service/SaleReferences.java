package com.sanigest.billing.service;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceLineCommand;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Cliente y productos de una factura o cotización, comprobados en sus servicios con el JWT del usuario. Los problemas se
 * acumulan en {@code errors}: el del cliente en {@code customerId}, el de cada producto en las líneas que lo usan.
 */
record SaleReferences(CustomerLookupClient customers, CatalogProductClient products) {

    static final String CUSTOMER_NOT_FOUND = "El cliente no existe en la empresa";
    static final String CUSTOMER_INACTIVE = "El cliente está inactivo";
    static final String PRODUCT_NOT_FOUND = "El producto no existe en la empresa";
    static final String PRODUCT_TYPE = "Debe ser un producto o un servicio";
    static final String PRODUCT_INACTIVE = "El producto está inactivo";

    /** Vacío si no existe o está inactivo (su error ya está en {@code errors}). */
    Optional<InvoiceCustomer> customer(long companyId, UUID customerId, String authorization, ValidationErrors errors) {
        var customer = customers.find(companyId, customerId, authorization);
        if (customer.isEmpty()) {
            errors.reject("customerId", CUSTOMER_NOT_FOUND);
        } else if (!customer.get().active()) {
            errors.reject("customerId", CUSTOMER_INACTIVE);
        }
        return customer.filter(InvoiceCustomer::active);
    }

    /** Solo los artículos que se pueden vender. */
    Map<UUID, CatalogItem> items(long companyId, List<InvoiceLineCommand> lines, String authorization,
            ValidationErrors errors) {
        var lineIndexes = new LinkedHashMap<UUID, List<Integer>>();
        for (int i = 0; i < lines.size(); i++) {
            lineIndexes.computeIfAbsent(lines.get(i).productId(), id -> new ArrayList<>()).add(i);
        }
        var items = new LinkedHashMap<UUID, CatalogItem>();
        lineIndexes.forEach((productId, indexes) -> {
            var item = products.find(companyId, productId, authorization);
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
        return items;
    }

    /** Precio de venta de cada artículo, sin ITBIS. */
    static Map<UUID, BigDecimal> prices(Map<UUID, CatalogItem> items) {
        var prices = new LinkedHashMap<UUID, BigDecimal>();
        items.forEach((id, item) -> {
            if (item.price() == null) {
                throw new ServiceException(ErrorCode.INTERNAL, "No se pudo obtener el precio del artículo en el catálogo");
            }
            prices.put(id, item.price());
        });
        return prices;
    }

    static void throwIfInvalid(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
