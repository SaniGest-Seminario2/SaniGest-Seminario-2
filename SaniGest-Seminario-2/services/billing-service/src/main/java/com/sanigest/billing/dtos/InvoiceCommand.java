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
    List<InvoiceLineCommand> lines,
    CashPayment cashPayment
) {

    public InvoiceCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
        cashPayment = cashPayment == null ? CashPayment.NONE : cashPayment;
    }

    /**
     * Las mismas líneas con el precio unitario del catálogo: el precio no lo decide quien factura (para rebajar está el
     * descuento). Los productos que no estén en {@code prices} conservan la línea tal cual (ya tienen su error).
     */
    public InvoiceCommand withUnitPrices(java.util.Map<UUID, java.math.BigDecimal> prices) {
        var priced = lines.stream()
            .map(l -> prices.containsKey(l.productId())
                ? new InvoiceLineCommand(l.productId(), l.quantity(), prices.get(l.productId()), l.discountPercent(),
                    l.itbisRate(), l.itbisExempt())
                : l)
            .toList();
        return new InvoiceCommand(companyId, customerId, receiptType, paymentCondition, issueDate, dueDate, notes,
            status, priced, cashPayment);
    }

    /** Sin notas: un log accidental no debe registrar datos fiscales. */
    @Override
    public String toString() {
        return "InvoiceCommand[companyId=" + companyId + ", status=" + status + "]";
    }
}
