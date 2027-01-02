package com.sanigest.catalog.inventory.dtos.view;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What an invoice asks for and cannot be set aside.
 *
 * @param lot       the one the invoice chose; {@code null} if what falls short is the product
 * @param available what can be sold of the lot or of the product
 * @param expired   the lot can no longer be sold
 */
public record StockShortage(UUID productId, String lot, BigDecimal available, boolean expired) {}
