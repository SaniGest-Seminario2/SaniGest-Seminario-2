package com.sanigest.catalog.dtos.view;

import java.math.BigDecimal;
import java.util.UUID;

/** The price of an item, without ITBIS, and the list that gave it. */
public record ListPrice(UUID productId, BigDecimal unitPrice, UUID priceListId, String priceListName) {}
