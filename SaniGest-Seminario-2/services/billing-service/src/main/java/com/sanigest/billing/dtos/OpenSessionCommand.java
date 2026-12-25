package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Apertura de turno ya validada en su forma ({@code CashPolicy}). */
public record OpenSessionCommand(long companyId, BigDecimal openingFloat, int durationHours, UUID idempotencyKey) {

    /** Sin importes. */
    @Override
    public String toString() {
        return "OpenSessionCommand[companyId=" + companyId + "]";
    }
}
