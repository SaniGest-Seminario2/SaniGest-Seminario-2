package com.sanigest.purchasing.dtos.command;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Quantity received of a product of the purchase.
 *
 * @param lot       the one it arrived in, only if the product is controlled by lot: a line for each one; otherwise {@code null}
 * @param expiresOn the last day on which it can be sold; {@code null} if it does not expire or its date does not change
 * @param serials   one for each unit, only if the product has serial numbers
 */
public record ReceptionLineCommand(UUID productId, BigDecimal quantity, String lot, LocalDate expiresOn, List<String> serials) {

    public static final int MAX_LOT = 60;

    public ReceptionLineCommand(UUID productId, BigDecimal quantity, String lot, LocalDate expiresOn) {
        this(productId, quantity, lot, expiresOn, List.of());
    }

    public ReceptionLineCommand(UUID productId, BigDecimal quantity) {
        this(productId, quantity, null, null);
    }
}
