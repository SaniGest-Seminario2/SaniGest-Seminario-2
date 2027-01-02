package com.sanigest.billing.utils.resolver;

import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.exceptions.SaleReferenceErrors;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.validation.ValidationErrors;

import java.time.LocalDate;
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

    /**
     * The lines with how many of its item's own unit theirs holds, which is the catalog's: the document stores it. The items missing in
     * {@code items} already have their error.
     */
    public static List<InvoiceLineCommand> withUnits(List<InvoiceLineCommand> lines, Map<UUID, CatalogItem> items, ValidationErrors errors) {
        var complete = new ArrayList<InvoiceLineCommand>();
        for (int i = 0; i < lines.size(); i++) {
            var line = lines.get(i);
            var item = items.get(line.productId());
            if (item == null || line.unit() == null || line.unit().equals(item.unit())) {
                complete.add(line);
                continue;
            }
            var factor = item.otherUnits().get(line.unit());
            if (factor == null) {
                errors.reject("lines[" + i + "].unit", SaleReferenceErrors.UNIT_NOT_SOLD);
                complete.add(line);
                continue;
            }
            var converted = line.withUnit(line.unit(), factor);
            if (converted.ownUnitQuantity().signum() == 0) errors.reject("lines[" + i + "].quantity", "greaterThan(min=0)");
            complete.add(converted);
        }
        return complete;
    }

    /**
     * Price of each item, for its own unit and without ITBIS: the one in the customer's price lists or, if none has it, its own. The four documents take it
     * from here, so they agree.
     *
     * @param date of the document
     */
    public Map<UUID, SalePrice> findPrices(long companyId, InvoiceCustomer customer, LocalDate date, List<InvoiceLineCommand> lines,
            Map<UUID, CatalogItem> items, String authorization) {
        var prices = new LinkedHashMap<UUID, SalePrice>();
        items.forEach((id, item) -> {
            if (item.price() == null) {
                throw new ServiceException(ErrorCode.INTERNAL, "The item's price could not be obtained from the catalog");
            }
            prices.put(id, SalePrice.own(item.price()));
        });
        prices.putAll(products.findListPrices(companyId, customer, date, InvoiceLineCommand.quantities(lines), authorization));
        return prices;
    }

    public static void throwIfInvalid(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
