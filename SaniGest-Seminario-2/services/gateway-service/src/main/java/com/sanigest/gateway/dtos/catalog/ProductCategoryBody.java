package com.sanigest.gateway.dtos.catalog;

import com.sanigest.contract.catalog.v1.CategoryKind;
import com.sanigest.gateway.openapi.AllowedValues;

import org.jspecify.annotations.Nullable;

/**
 * Category of the company's items.
 *
 * @param systemCode {@code null} in the ones the company created
 * @param name {@code null}: the one of {@code systemCode}, in the user's language
 * @param parentId {@code null} in a main category
 */
public record ProductCategoryBody(
    String id,
    long companyId,
    @AllowedValues({"OFFICE_SUPPLIES", "TECHNOLOGY", "MERCHANDISE", "FOOD_AND_BEVERAGES", "CONSULTING", "MAINTENANCE",
        "PROFESSIONAL_SERVICES", "OTHER"}) @Nullable String systemCode,
    @Nullable String name,
    @Nullable String parentId,
    @AllowedValues(of = CategoryKind.class) String kind,
    boolean active,
    long version
) {}
