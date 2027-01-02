package com.sanigest.purchasing.dtos.view;

import java.math.BigDecimal;
import java.util.UUID;

/** A product of the purchase, adding up all its lines and everything received, in its own unit. */
public record ReceptionProduct(UUID productId, String productName, BigDecimal ordered, BigDecimal received) {

    public BigDecimal pending() {
        return ordered.subtract(received).max(BigDecimal.ZERO);
    }
}
