package com.sanigest.purchasing.dtos.command;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Line already parsed: {@code productId} in purchases, {@code description} in assets. A value that could not
 * be parsed arrives as {@code null} and its error is already recorded.
 */
public record PurchaseLineCommand(
    UUID productId,
    String description,
    BigDecimal quantity,
    BigDecimal unitCost,
    BigDecimal discountPercent,
    BigDecimal itbisRate
) {}
