package com.sanigest.billing.dtos.command;

import com.sanigest.billing.enums.category.MovementCategory;
import com.sanigest.billing.enums.type.MovementTaxType;
import com.sanigest.billing.enums.type.MovementType;
import com.sanigest.billing.enums.type.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Creation of a manual movement. {@code category}, {@code method} and {@code party} are {@code null} in a transfer;
 * {@code taxType}, in everything that is not a tax payment.
 */
public record RegisterMovementCommand(
    long companyId,
    MovementType type,
    LocalDate date,
    MovementCategory category,
    MovementTaxType taxType,
    String concept,
    PaymentMethod method,
    UUID accountId,
    UUID destinationAccountId,
    String party,
    String reference,
    BigDecimal amount,
    String notes,
    UUID idempotencyKey
) {

    /** No amount, concept, third parties or notes. */
    @Override
    public String toString() {
        return "RegisterMovementCommand[companyId=" + companyId + ", type=" + type + ", date=" + date + "]";
    }
}
