package com.sanigest.billing.utils.resolver;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.exceptions.SaleReferenceErrors;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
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
public record SaleReferenceResolver(CustomerLookupClient customers, CatalogProductClient products) {

    /** Empty if they do not exist or are inactive (their error is already in {@code errors}). */
    public Optional<InvoiceCustomer> findCustomer(long companyId, UUID customerId, String authorization,
        ValidationErrors errors) {
        var customer = customers.find(companyId, customerId, authorization);
        if (customer.isEmpty()) {
            errors.reject("customerId", SaleReferenceErrors.CUSTOMER_NOT_FOUND);
        } else if (!customer.get().active()) {
            errors.reject("customerId", SaleReferenceErrors.CUSTOMER_INACTIVE);
        }
        return customer.filter(InvoiceCustomer::active);
    }

    /** Only the items that can be sold. */
    public Map<UUID, CatalogItem> findItems(long companyId, List<InvoiceLineCommand> lines, String authorization,
            ValidationErrors errors) {
        var lineIndexes = new LinkedHashMap<UUID, List<Integer>>();
        for (int i = 0; i < lines.size(); i++) {
            lineIndexes.computeIfAbsent(lines.get(i).productId(), id -> new ArrayList<>()).add(i);
        }
        var items = new LinkedHashMap<UUID, CatalogItem>();
        lineIndexes.forEach((productId, indexes) -> {
            var item = products.find(companyId, productId, authorization);
            String problem = item.isEmpty() ? SaleReferenceErrors.PRODUCT_NOT_FOUND
                : item.get().type() == null ? SaleReferenceErrors.PRODUCT_TYPE
                : item.get().hasVariants() ? SaleReferenceErrors.PRODUCT_HAS_VARIANTS
                : !item.get().active() ? SaleReferenceErrors.PRODUCT_INACTIVE
                : null;
            if (problem == null) {
                items.put(productId, item.get());
            } else {
                indexes.forEach(index -> errors.reject("lines[" + index + "].productId", problem));
            }
        });
        return items;
    }

    /** Sale price of each item, without ITBIS. */
    public static Map<UUID, BigDecimal> catalogPrices(Map<UUID, CatalogItem> items) {
        var prices = new LinkedHashMap<UUID, BigDecimal>();
        items.forEach((id, item) -> {
            if (item.price() == null) {
                throw new ServiceException(ErrorCode.INTERNAL, "The item's price could not be obtained from the catalog");
            }
            prices.put(id, item.price());
        });
        return prices;
    }

    public static void throwIfInvalid(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
