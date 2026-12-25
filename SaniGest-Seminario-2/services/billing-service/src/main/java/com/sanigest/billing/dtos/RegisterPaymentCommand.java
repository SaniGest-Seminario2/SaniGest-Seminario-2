package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** Cobro ya validado en su forma ({@code PaymentPolicy}). Saldo, fechas y versión los comprueba el servicio. */
public record RegisterPaymentCommand(
    long companyId,
    UUID invoiceId,
    BigDecimal amount,
    LocalDate paymentDate,
    PaymentMethod method,
    UUID accountId,
    String reference,
    String notes,
    long invoiceVersion,
    UUID idempotencyKey
) {

    /** Sin importe, referencia ni notas. */
    @Override
    public String toString() {
        return "RegisterPaymentCommand[companyId=" + companyId + ", invoiceId=" + invoiceId + ", method=" + method + "]";
    }
}
