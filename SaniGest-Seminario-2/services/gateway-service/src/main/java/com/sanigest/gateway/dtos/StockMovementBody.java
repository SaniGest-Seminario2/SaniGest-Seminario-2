package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Movement of the stock history. {@code quantity} is signed ({@code "-2.5"} is stock going out);
 * {@code documentId} and {@code documentNumber} are {@code null} if it was not caused by a purchase, an
 * invoice or an adjustment. {@code reason} and {@code notes} only come in an adjustment.
 */
public record StockMovementBody(String id, String kind, String quantity, String stockAfter, String documentId,
        String documentNumber, Instant occurredAt, String reason, String notes) {}
