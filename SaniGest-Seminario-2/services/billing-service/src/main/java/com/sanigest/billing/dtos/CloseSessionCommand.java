package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.UUID;

/** Arqueo y cierre ya validado en su forma. La diferencia y las notas obligatorias las comprueba el servicio. */
public record CloseSessionCommand(long companyId, UUID sessionId, BigDecimal countedCash, String notes, long version,
        UUID idempotencyKey) {

    /** Sin importes ni notas. */
    @Override
    public String toString() {
        return "CloseSessionCommand[companyId=" + companyId + ", sessionId=" + sessionId + "]";
    }
}
