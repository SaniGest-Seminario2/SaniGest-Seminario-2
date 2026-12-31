package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Quantity received of a product of the purchase.
 *
 * @param lot       the one it arrived in, only if the product is controlled by lot: a line for each one; otherwise {@code null}
 * @param expiresOn the last day on which it can be sold; {@code null} if it does not expire or its date does not change
 */
public record ReceptionLineCommand(UUID productId, BigDecimal quantity, String lot, LocalDate expiresOn) {

    public static final int MAX_LOT = 60;

    public ReceptionLineCommand(UUID productId, BigDecimal quantity) {
        this(productId, quantity, null, null);
    }
}
