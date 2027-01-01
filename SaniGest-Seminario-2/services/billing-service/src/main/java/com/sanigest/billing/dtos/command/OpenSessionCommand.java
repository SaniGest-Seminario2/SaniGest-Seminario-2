package com.sanigest.billing.dtos.command;

import java.math.BigDecimal;
import java.util.UUID;

/** Shift opening with its form already validated ({@code CashPolicy}). */
public record OpenSessionCommand(long companyId, BigDecimal openingFloat, int durationHours, UUID idempotencyKey) {

    /** No amounts. */
    @Override
    public String toString() {
        return "OpenSessionCommand[companyId=" + companyId + "]";
    }
}
