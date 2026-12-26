package com.sanigest.billing.dtos;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Campos editables de una cotización. Lo valida {@code QuotePolicy}; los importes y la fecha los pone el servicio. */
public record QuoteCommand(long companyId, UUID customerId, LocalDate validUntil, String notes,
        List<InvoiceLineCommand> lines) {

    public QuoteCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public QuoteCommand withLines(List<InvoiceLineCommand> priced) {
        return new QuoteCommand(companyId, customerId, validUntil, notes, priced);
    }

    /** Sin notas ni líneas: un log accidental no debe registrar datos comerciales. */
    @Override
    public String toString() {
        return "QuoteCommand[companyId=" + companyId + "]";
    }
}
