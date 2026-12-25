package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.AssetCategory;
import com.sanigest.purchasing.enums.PaymentCondition;
import com.sanigest.purchasing.enums.PurchaseStatus;
import com.sanigest.purchasing.enums.PurchaseType;
import com.sanigest.purchasing.enums.ReceiptType;
import com.sanigest.purchasing.enums.ReceptionStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Campos editables de una compra, gasto o activo, comunes al alta y la edición. Lo construye el mapper gRPC y lo
 * valida {@code PurchasePolicy}; los importes no viajan: los calcula el servicio.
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
    CashPayment cashPayment
) {

    public PurchaseCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        cashPayment = cashPayment == null ? CashPayment.NONE : cashPayment;
    }

    /** Sin notas ni NCF: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "PurchaseCommand[companyId=" + companyId + ", type=" + type + ", status=" + status + "]";
    }
}
