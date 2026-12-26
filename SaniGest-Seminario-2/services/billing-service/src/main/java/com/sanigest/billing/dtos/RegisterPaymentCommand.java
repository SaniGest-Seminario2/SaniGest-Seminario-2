package com.sanigest.billing.dtos;

import com.sanigest.billing.enums.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Cobro ya validado en su forma ({@code PaymentPolicy}). Saldo, fechas y versión los comprueba el servicio. {@code amount}
 * es lo que baja el saldo, con lo que retuvo el cliente; el dinero que entra es el resto.
 */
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
    UUID idempotencyKey,
    BigDecimal isrWithheld,
    BigDecimal itbisWithheld
) {

    public RegisterPaymentCommand {
        isrWithheld = isrWithheld == null ? BigDecimal.ZERO : isrWithheld;
        itbisWithheld = itbisWithheld == null ? BigDecimal.ZERO : itbisWithheld;
    }

    /** Sin retenciones. */
    public RegisterPaymentCommand(long companyId, UUID invoiceId, BigDecimal amount, LocalDate paymentDate,
            PaymentMethod method, UUID accountId, String reference, String notes, long invoiceVersion,
            UUID idempotencyKey) {
        this(companyId, invoiceId, amount, paymentDate, method, accountId, reference, notes, invoiceVersion,
            idempotencyKey, null, null);
    }

    public BigDecimal withheld() {
        return isrWithheld.add(itbisWithheld);
    }

    /** El cliente entregó solo la constancia de lo que retuvo: no entra dinero, así que no hay medio ni cuenta. */
    public boolean onlyWithheld() {
        return amount != null && withheld().signum() > 0 && withheld().compareTo(amount) == 0;
    }

    /** Sin importe, referencia ni notas. */
    @Override
    public String toString() {
        return "RegisterPaymentCommand[companyId=" + companyId + ", invoiceId=" + invoiceId + ", method=" + method + "]";
    }
}
