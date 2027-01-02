package com.sanigest.gateway.dtos.catalog;

import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.gateway.openapi.AllowedValues;

import java.util.List;

import org.jspecify.annotations.Nullable;

/** A price list without its prices, only how many. The rest, as in {@link PriceListBody}. */
public record PriceListSummaryBody(
    String id,
    String name,
    boolean active,
    @Nullable String validFrom,
    @Nullable String validTo,
    @AllowedValues(of = CustomerCategory.class) List<String> customerCategories,
    int itemCount,
    int customerCount
) {}
