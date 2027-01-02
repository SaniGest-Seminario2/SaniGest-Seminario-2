package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.entity.embeddable.PurchaseTaxes;
import com.sanigest.purchasing.enums.category.AssetCategory;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.CostType;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.enums.type.ReceiptType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Editable fields of a purchase, expense or asset, common to creation and edit. The gRPC mapper builds it and
 * {@code PurchasePolicy} validates it; the amounts do not travel: the service calculates them.
 * {@code costType} and {@code servicesAmount} without a value take the type's usual one. {@code withholding} is
 * only accepted when registering in cash: on credit it is withheld in each payment. {@code warehouse} is a note;
 * {@code warehouseId}, where the goods enter ({@code null}: the default one when registering).
 */
public record PurchaseCommand(
    long companyId,
    PurchaseType type,
    UUID supplierId,
    LocalDate documentDate,
    String supplierInvoiceNumber,
    ReceiptType receiptType,
    String ncf,
    PaymentCondition paymentCondition,
    LocalDate dueDate,
    String notes,
    PurchaseStatus status,
    List<PurchaseLineCommand> lines,
    ReceptionStatus receptionStatus,
    String warehouse,
    AssetCategory assetCategory,
    ExpenseCommand expense,
    CashPayment cashPayment,
    CostType costType,
    BigDecimal servicesAmount,
    WithholdingCommand withholding,
    PurchaseTaxes taxes,
    UUID warehouseId
) {

    /** Without withholdings, other taxes or a warehouse. */
    public PurchaseCommand(long companyId, PurchaseType type, UUID supplierId, LocalDate documentDate,
            String supplierInvoiceNumber, ReceiptType receiptType, String ncf, PaymentCondition paymentCondition,
            LocalDate dueDate, String notes, PurchaseStatus status, List<PurchaseLineCommand> lines,
            ReceptionStatus receptionStatus, String warehouse, AssetCategory assetCategory, ExpenseCommand expense,
            CashPayment cashPayment, CostType costType, BigDecimal servicesAmount) {
        this(companyId, type, supplierId, documentDate, supplierInvoiceNumber, receiptType, ncf, paymentCondition,
            dueDate, notes, status, lines, receptionStatus, warehouse, assetCategory, expense, cashPayment, costType,
            servicesAmount, WithholdingCommand.NONE, PurchaseTaxes.NONE, null);
    }

    public PurchaseCommand withLines(List<PurchaseLineCommand> others) {
        return new PurchaseCommand(companyId, type, supplierId, documentDate, supplierInvoiceNumber, receiptType, ncf,
            paymentCondition, dueDate, notes, status, others, receptionStatus, warehouse, assetCategory, expense,
            cashPayment, costType, servicesAmount, withholding, taxes, warehouseId);
    }

    public PurchaseCommand withWarehouse(UUID id) {
        return new PurchaseCommand(companyId, type, supplierId, documentDate, supplierInvoiceNumber, receiptType, ncf,
            paymentCondition, dueDate, notes, status, lines, receptionStatus, warehouse, assetCategory, expense,
            cashPayment, costType, servicesAmount, withholding, taxes, id);
    }

    public PurchaseCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        cashPayment = cashPayment == null ? CashPayment.NONE : cashPayment;
        withholding = withholding == null ? WithholdingCommand.NONE : withholding;
        taxes = taxes == null ? PurchaseTaxes.NONE : taxes;
    }

    /** Without notes or NCF: an accidental log must not record fiscal data. */
    @Override
    public String toString() {
        return "PurchaseCommand[companyId=" + companyId + ", type=" + type + ", status=" + status + "]";
    }
}
