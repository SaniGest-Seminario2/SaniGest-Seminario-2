package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.MovementAccount;
import com.sanigest.billing.enums.MovementType;
import com.sanigest.billing.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Alta de un movimiento manual. {@code category}, {@code method} y {@code party} son {@code null} en una transferencia. */
public record RegisterMovementCommand(
    long companyId,
    MovementType type,
    LocalDate date,
    String category,
    String concept,
    PaymentMethod method,
    MovementAccount account,
    MovementAccount destinationAccount,
    String party,
    String reference,
    BigDecimal amount,
    String notes,
    UUID idempotencyKey
) {

    /** Sin importe, concepto, terceros ni notas. */
    @Override
    public String toString() {
        return "RegisterMovementCommand[companyId=" + companyId + ", type=" + type + ", date=" + date + "]";
    }
}
