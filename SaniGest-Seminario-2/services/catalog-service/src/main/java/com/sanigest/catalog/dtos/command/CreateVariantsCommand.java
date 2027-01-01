package com.sanigest.catalog.dtos.command;

import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.enums.type.ProductTracking;

import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Variants to create under an item.
 *
 * @param expectedVersion the parent's, as the client read it
 * @param attributes      the parent's, with all their values
 * @param trackInventory  like {@code tracking} and {@code minStock}, the same for all the variants
 */
public record CreateVariantsCommand(
    @Positive(message = "positiveId")
    long companyId,
    UUID parentId,
    long expectedVersion,
    List<ProductAttribute> attributes,
    List<NewVariant> variants,
    boolean trackInventory,
    ProductTracking tracking,
    BigDecimal minStock
) {}
