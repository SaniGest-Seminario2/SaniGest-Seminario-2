package com.sanigest.gateway.dtos.catalog;

import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/**
 * A price list with its prices.
 *
 * @param validFrom     included, like {@code validTo}; {@code null}: no limit
 * @param customerCount customers who have it assigned
 */
public record PriceListBody(
    String id,
    long companyId,
    String name,
    boolean active,
    @Nullable String validFrom,
    @Nullable String validTo,
    @AllowedValues(of = CustomerCategory.class) List<String> customerCategories,
    List<PriceListItemBody> items,
    int customerCount,
    long version
) {}
