package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Turno de caja. {@code countedCash}, {@code difference}, {@code closedAt}, {@code closedBy} y {@code notes} son {@code null} mientras está abierto. */
public record CashSessionBody(String id, String number, String cashierId, String openedBy, Instant openedAt,
        String openingFloat, String status, long version, CashSessionTotalsBody totals, String countedCash,
        String difference, Instant closedAt, String closedBy, String notes) {}
