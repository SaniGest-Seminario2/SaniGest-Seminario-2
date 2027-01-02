package com.sanigest.purchasing.dtos.command;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Receipt of goods already validated in its form ({@code ReceptionPolicy}). The service checks what is pending, the date and the version. Without {@code warehouseId}, it enters the purchase's. */
public record RegisterReceptionCommand(
    long companyId,
    UUID purchaseId,
    LocalDate receptionDate,
    String notes,
    List<ReceptionLineCommand> lines,
    long purchaseVersion,
    UUID idempotencyKey,
    UUID warehouseId
) {

    public RegisterReceptionCommand {
        lines = List.copyOf(lines);
    }

    public RegisterReceptionCommand withWarehouse(UUID id) {
        return new RegisterReceptionCommand(companyId, purchaseId, receptionDate, notes, lines, purchaseVersion,
            idempotencyKey, id);
    }

    /** Without notes. */
    @Override
    public String toString() {
        return "RegisterReceptionCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
    }
}
