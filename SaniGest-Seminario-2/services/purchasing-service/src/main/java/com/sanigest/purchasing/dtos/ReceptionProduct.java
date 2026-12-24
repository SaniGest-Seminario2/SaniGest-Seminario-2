package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Un producto de la compra, sumando todas sus líneas y todo lo recibido. */
public record ReceptionProduct(UUID productId, String productName, BigDecimal ordered, BigDecimal received) {

    public BigDecimal pending() {
        return ordered.subtract(received).max(BigDecimal.ZERO);
    }
}
