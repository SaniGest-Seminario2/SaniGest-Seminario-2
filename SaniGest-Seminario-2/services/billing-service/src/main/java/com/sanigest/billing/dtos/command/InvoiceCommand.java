package com.sanigest.billing.dtos.command;

import com.sanigest.billing.entity.embeddable.SaleTaxes;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Editable fields of an invoice, common to creation and editing. The gRPC mapper builds it and
 * {@code InvoicePolicy} validates it; the amounts and the NCF do not travel: the service assigns them.
 *
 * @param incomeType {@code null}: from operations
 * @param taxes      {@code null}: none
 * @param warehouseId the one the goods leave from; {@code null}: the default one when issuing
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
    SaleTaxes taxes,
    UUID warehouseId
) {

    public InvoiceCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        cashPayment = cashPayment == null ? CashPayment.NONE : cashPayment;
        incomeType = incomeType == null ? IncomeType.OPERATIONS : incomeType;
        taxes = taxes == null ? SaleTaxes.NONE : taxes;
    }

    /** See {@link InvoiceLineCommand#withUnitPrices}. */
    public InvoiceCommand withUnitPrices(java.util.Map<UUID, com.sanigest.billing.dtos.integration.SalePrice> prices) {
        return new InvoiceCommand(companyId, customerId, receiptType, paymentCondition, issueDate, dueDate, notes,
            status, InvoiceLineCommand.withUnitPrices(lines, prices), cashPayment, incomeType, taxes, warehouseId);
    }

    public InvoiceCommand withLines(List<InvoiceLineCommand> others) {
        return new InvoiceCommand(companyId, customerId, receiptType, paymentCondition, issueDate, dueDate, notes,
            status, others, cashPayment, incomeType, taxes, warehouseId);
    }

    public InvoiceCommand withWarehouse(UUID id) {
        return new InvoiceCommand(companyId, customerId, receiptType, paymentCondition, issueDate, dueDate, notes,
            status, lines, cashPayment, incomeType, taxes, id);
    }

    /** Without notes: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "InvoiceCommand[companyId=" + companyId + ", status=" + status + "]";
    }
}
