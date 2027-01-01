package com.sanigest.billing.dtos.command;

import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.RecurrenceFrequency;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Editable fields of a recurring invoice. {@code RecurringInvoicePolicy} validates it; the service sets the amounts.
 *
 * @param endDate    last possible date; {@code null} if it does not end
 * @param creditDays days to pay; 0 if it is cash
 * @param incomeType {@code null}: from operations
 */
public record RecurringInvoiceCommand(long companyId, UUID customerId, RecurrenceFrequency frequency, LocalDate nextDate,
        LocalDate endDate, int creditDays, String notes, List<InvoiceLineCommand> lines, IncomeType incomeType) {

    public RecurringInvoiceCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        incomeType = incomeType == null ? IncomeType.OPERATIONS : incomeType;
    }

    public RecurringInvoiceCommand withLines(List<InvoiceLineCommand> priced) {
        return new RecurringInvoiceCommand(companyId, customerId, frequency, nextDate, endDate, creditDays, notes, priced,
            incomeType);
    }

    /** Without notes or lines: an accidental log must not record business data. */
    @Override
    public String toString() {
        return "RecurringInvoiceCommand[companyId=" + companyId + "]";
    }
}
