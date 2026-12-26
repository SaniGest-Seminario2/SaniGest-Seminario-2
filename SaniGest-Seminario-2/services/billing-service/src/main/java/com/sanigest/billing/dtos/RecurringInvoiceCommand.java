package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.RecurrenceFrequency;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Campos editables de una factura recurrente. Lo valida {@code RecurringInvoicePolicy}; los importes los pone el servicio.
 *
 * @param endDate    última fecha posible; {@code null} si no termina
 * @param creditDays días para pagar; 0 si es de contado
 * @param incomeType {@code null}: por operaciones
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

    /** Sin notas ni líneas: un log accidental no debe registrar datos comerciales. */
    @Override
    public String toString() {
        return "RecurringInvoiceCommand[companyId=" + companyId + "]";
    }
}
