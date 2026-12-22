package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Línea ya interpretada. Un valor que no se pudo interpretar llega como {@code null} y su error ya está registrado. */
public record InvoiceLineCommand(
    UUID productId,
    BigDecimal quantity,
    BigDecimal unitPrice,
    BigDecimal discountPercent,
    BigDecimal itbisRate,
    boolean itbisExempt
) {}
