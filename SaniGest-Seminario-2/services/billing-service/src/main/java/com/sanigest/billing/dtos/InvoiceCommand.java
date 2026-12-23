package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.billing.enums.InvoiceStatus;
import com.sanigest.billing.enums.PaymentCondition;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Campos editables de una factura, comunes al alta y la edición. Lo construye el mapper gRPC y lo valida
 * {@code InvoicePolicy}; los importes y el NCF no viajan: los asigna el servicio.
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
    List<InvoiceLineCommand> lines
) {

    public InvoiceCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    /** Sin notas: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "InvoiceCommand[companyId=" + companyId + ", status=" + status + "]";
    }
}
