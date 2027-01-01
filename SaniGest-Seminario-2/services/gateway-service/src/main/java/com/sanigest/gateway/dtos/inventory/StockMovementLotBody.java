package com.sanigest.gateway.dtos.inventory;

import org.jspecify.annotations.Nullable;

/** Units of a lot in a movement, signed like it. {@code lot} is {@code null} for the units without one. */
public record StockMovementLotBody(@Nullable String lot, @Nullable String expiresOn, String quantity) {}
