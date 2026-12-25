package com.sanigest.purchasing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Línea ya interpretada: {@code productId} en compras, {@code description} en activos. Un valor que no se pudo
 * interpretar llega como {@code null} y su error ya está registrado.
 */
public record PurchaseLineCommand(
    UUID productId,
    String description,
    BigDecimal quantity,
    BigDecimal unitCost,
    BigDecimal discountPercent,
    BigDecimal itbisRate
) {}
