package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Quantity received of a product of the purchase. */
public record ReceptionLineCommand(UUID productId, BigDecimal quantity) {}
