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
 * Customer and products of an invoice or quote, checked in their services with the user's JWT. The problems accumulate
 * in {@code errors}: the customer's in {@code customerId}, each product's on the lines that use it.
 */
record SaleReferences(CustomerLookupClient customers, CatalogProductClient products) {

    static final String CUSTOMER_NOT_FOUND = "El cliente no existe en la empresa";
    static final String CUSTOMER_INACTIVE = "El cliente está inactivo";
    static final String PRODUCT_NOT_FOUND = "El producto no existe en la empresa";
    static final String PRODUCT_TYPE = "Debe ser un producto o un servicio";
    static final String PRODUCT_INACTIVE = "El producto está inactivo";

    /** Empty if they do not exist or are inactive (their error is already in {@code errors}). */
    Optional<InvoiceCustomer> customer(long companyId, UUID customerId, String authorization, ValidationErrors errors) {
        var customer = customers.find(companyId, customerId, authorization);
        if (customer.isEmpty()) {
            errors.reject("customerId", CUSTOMER_NOT_FOUND);
        } else if (!customer.get().active()) {
            errors.reject("customerId", CUSTOMER_INACTIVE);
        }
        return customer.filter(InvoiceCustomer::active);
    }

    /** Only the items that can be sold. */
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

    /** Sale price of each item, without ITBIS. */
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
