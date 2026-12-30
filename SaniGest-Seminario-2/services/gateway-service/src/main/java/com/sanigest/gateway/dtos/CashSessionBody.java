package com.sanigest.gateway.dtos;

import java.time.Instant;

/** Cash register shift. {@code countedCash}, {@code difference}, {@code closedAt}, {@code closedBy} and {@code notes} are {@code null} while it is open; {@code expiresAt}, in shifts without an expiry. */
public record CashSessionBody(String id, String number, String cashierId, String openedBy, Instant openedAt,
        Instant expiresAt, boolean expired, String openingFloat, String status, long version, CashSessionTotalsBody totals, String countedCash,
        String difference, Instant closedAt, String closedBy, String notes) {}
