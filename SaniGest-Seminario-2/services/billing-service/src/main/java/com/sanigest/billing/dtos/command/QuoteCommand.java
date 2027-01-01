package com.sanigest.billing.dtos.command;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Editable fields of a quote. {@code QuotePolicy} validates it; the service sets the amounts and the date. */
public record QuoteCommand(long companyId, UUID customerId, LocalDate validUntil, String notes,
        List<InvoiceLineCommand> lines) {

    public QuoteCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public QuoteCommand withLines(List<InvoiceLineCommand> priced) {
        return new QuoteCommand(companyId, customerId, validUntil, notes, priced);
    }

    /** Without notes or lines: an accidental log must not record business data. */
    @Override
    public String toString() {
        return "QuoteCommand[companyId=" + companyId + "]";
    }
}
