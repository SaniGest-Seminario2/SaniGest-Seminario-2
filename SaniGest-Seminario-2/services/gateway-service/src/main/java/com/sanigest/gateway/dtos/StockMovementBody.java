package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Movimiento del historial de existencias. {@code quantity} lleva signo ({@code "-2.5"} es una salida);
 * {@code documentId} y {@code documentNumber} son {@code null} si no lo causó una compra, una factura ni un
 * ajuste. {@code reason} y {@code notes} solo vienen en un ajuste.
 */
public record StockMovementBody(String id, String kind, String quantity, String stockAfter, String documentId,
        String documentNumber, Instant occurredAt, String reason, String notes) {}
