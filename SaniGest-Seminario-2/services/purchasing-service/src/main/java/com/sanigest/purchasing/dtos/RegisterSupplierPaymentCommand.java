package com.sanigest.purchasing.dtos;

import com.sanigest.purchasing.enums.SupplierPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * {@code amount} es lo que baja el saldo; el dinero que sale es ese importe menos lo retenido. Pago ya validado en su forma ({@code SupplierPaymentPolicy}). Saldo, fechas y versión los comprueba
 * el servicio.
 */
public record RegisterSupplierPaymentCommand(
    long companyId,
    UUID purchaseId,
    BigDecimal amount,
    LocalDate paymentDate,
    SupplierPaymentMethod method,
    UUID accountId,
    String reference,
    String notes,
    long purchaseVersion,
    UUID idempotencyKey,
    WithholdingCommand withholding
) {

    /** Sin retenciones. */
    public RegisterSupplierPaymentCommand(long companyId, UUID purchaseId, BigDecimal amount, LocalDate paymentDate,
            SupplierPaymentMethod method, UUID accountId, String reference, String notes, long purchaseVersion,
            UUID idempotencyKey) {
        this(companyId, purchaseId, amount, paymentDate, method, accountId, reference, notes, purchaseVersion,
            idempotencyKey, WithholdingCommand.NONE);
    }

    /** Sin importe, referencia ni notas. */
    @Override
    public String toString() {
        return "RegisterSupplierPaymentCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + ", method="
            + method + "]";
    }
}
