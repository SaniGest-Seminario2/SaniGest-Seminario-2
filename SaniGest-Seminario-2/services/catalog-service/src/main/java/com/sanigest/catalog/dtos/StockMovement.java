package com.sanigest.catalog.dtos;

import com.sanigest.catalog.enums.StockAdjustmentReason;
import com.sanigest.catalog.enums.StockMovementKind;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Movimiento del historial.
 *
 * @param quantity con signo, la del documento: una salida mayor que las existencias la conserva completa y deja
 *     {@code stockAfter} en 0
 * @param documentId {@code null} si no lo causó una compra, una factura ni un ajuste
 * @param reason motivo del ajuste; {@code null} en los demás movimientos, igual que {@code notes}
 */
public record StockMovement(long id, StockMovementKind kind, BigDecimal quantity, BigDecimal stockAfter,
        UUID documentId, String documentNumber, Instant occurredAt, StockAdjustmentReason reason,
        String notes) {}
