package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * What an invoice cannot take out.
 *
 * @param lot     the one its lines chose; {@code null} if what falls short is the product
 * @param expired the lot can no longer be sold
 */
public record StockShortage(UUID productId, String lot, BigDecimal available, boolean expired) {

    public boolean concerns(InvoiceLineCommand line) {
        return productId.equals(line.productId()) && (lot == null || lot.equals(line.lot()));
    }
}
