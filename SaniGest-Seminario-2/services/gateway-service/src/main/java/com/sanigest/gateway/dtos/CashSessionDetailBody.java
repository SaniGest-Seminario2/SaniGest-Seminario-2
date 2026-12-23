package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** Ficha del turno: sus campos más {@code collections}, del más reciente al más antiguo. */
public record CashSessionDetailBody(String id, String number, String cashierId, String openedBy, Instant openedAt,
        String openingFloat, String status, long version, CashSessionTotalsBody totals, String countedCash,
        String difference, Instant closedAt, String closedBy, String notes, List<CashCollectionBody> collections) {}
