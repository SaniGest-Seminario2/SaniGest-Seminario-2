package com.sanigest.gateway.dtos.cash;

import com.sanigest.contract.billing.v1.CashSessionStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/** Cash register shift. {@code countedCash}, {@code difference}, {@code closedAt}, {@code closedBy} and {@code notes} are {@code null} while it is open; {@code expiresAt}, in shifts without an expiry. */
public record CashSessionBody(
    String id,
    String number,
    String cashierId,
    String openedBy,
    Instant openedAt,
    @Nullable Instant expiresAt,
    boolean expired,
    String openingFloat,
    @AllowedValues(of = CashSessionStatus.class) String status,
    long version,
    CashSessionTotalsBody totals,
    @Nullable String countedCash,
    @Nullable String difference,
    @Nullable Instant closedAt,
    @Nullable String closedBy,
    @Nullable String notes
) {}
