package com.sanigest.purchasing.dtos;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Recepción ya validada en su forma ({@code ReceptionPolicy}). Lo pendiente, la fecha y la versión los comprueba el servicio. */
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

    /** Sin notas. */
    @Override
    public String toString() {
        return "RegisterReceptionCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + "]";
    }
}
