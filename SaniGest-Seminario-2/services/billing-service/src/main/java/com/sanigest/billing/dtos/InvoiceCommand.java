package com.sanigest.billing.dtos;

import com.sanigest.billing.entity.SaleTaxes;
import com.sanigest.billing.enums.IncomeType;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Campos editables de una factura, comunes al alta y la edición. Lo construye el mapper gRPC y lo valida
 * {@code InvoicePolicy}; los importes y el NCF no viajan: los asigna el servicio.
 *
 * @param incomeType {@code null}: por operaciones
 * @param taxes      {@code null}: ninguno
 */
public record InvoiceCommand(
    long companyId,
    UUID customerId,
    InvoiceReceiptType receiptType,
    PaymentCondition paymentCondition,
    LocalDate issueDate,
    LocalDate dueDate,
    String notes,
    InvoiceStatus status,
    List<InvoiceLineCommand> lines,
    CashPayment cashPayment,
    IncomeType incomeType,
    SaleTaxes taxes
) {

    public InvoiceCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        cashPayment = cashPayment == null ? CashPayment.NONE : cashPayment;
        incomeType = incomeType == null ? IncomeType.OPERATIONS : incomeType;
        taxes = taxes == null ? SaleTaxes.NONE : taxes;
    }

    /** Ver {@link InvoiceLineCommand#withUnitPrices}. */
    public InvoiceCommand withUnitPrices(java.util.Map<UUID, java.math.BigDecimal> prices) {
        return new InvoiceCommand(companyId, customerId, receiptType, paymentCondition, issueDate, dueDate, notes,
            status, InvoiceLineCommand.withUnitPrices(lines, prices), cashPayment, incomeType, taxes);
    }

    /** Sin notas: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "InvoiceCommand[companyId=" + companyId + ", status=" + status + "]";
    }
}
