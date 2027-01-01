package com.sanigest.billing.dtos.command;

import java.math.BigDecimal;
import java.util.UUID;

/** Count and closing with their form already validated. The service checks the difference and the required notes. */
public record CloseSessionCommand(long companyId, UUID sessionId, BigDecimal countedCash, String notes, long version,
        UUID idempotencyKey) {

    /** No amounts or notes. */
    @Override
    public String toString() {
        return "CloseSessionCommand[companyId=" + companyId + ", sessionId=" + sessionId + "]";
    }
}
