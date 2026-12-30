package com.sanigest.purchasing.dtos;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Receipt of goods already validated in its form ({@code ReceptionPolicy}). The service checks what is pending, the date and the version. */
public record RegisterReceptionCommand(
    long companyId,
    UUID purchaseId,
    LocalDate receptionDate,
    String notes,
    List<ReceptionLineCommand> lines,
    long purchaseVersion,
    UUID idempotencyKey
) {

    public RegisterReceptionCommand {
        lines = List.copyOf(lines);
    }

    /** Without notes. */
    @Override
    public String toString() {
        return "RegisterReceptionCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
    }
}
