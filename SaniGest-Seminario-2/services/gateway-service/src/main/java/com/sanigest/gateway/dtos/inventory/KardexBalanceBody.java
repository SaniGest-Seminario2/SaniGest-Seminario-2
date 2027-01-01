package com.sanigest.gateway.dtos.inventory;

import org.jspecify.annotations.Nullable;

/** Units and what they are worth. {@code value} is {@code null} without {@code PRODUCTS_COST_READ} and for a single warehouse. */
public record KardexBalanceBody(String quantity, @Nullable String value) {}
