package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Cantidad recibida de un producto de la compra. */
public record ReceptionLineCommand(UUID productId, BigDecimal quantity) {}
