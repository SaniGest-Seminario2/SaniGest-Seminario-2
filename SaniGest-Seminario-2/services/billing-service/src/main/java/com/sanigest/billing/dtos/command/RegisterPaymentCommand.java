package com.sanigest.billing.dtos.command;

import com.sanigest.billing.enums.type.PaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Collection with its form already validated ({@code PaymentPolicy}). The service checks balance, dates and version.
 * {@code amount} is what lowers the balance, including what the customer withheld; the money that comes in is the rest.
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

    /** Without withholdings. */
    public RegisterPaymentCommand(long companyId, UUID invoiceId, BigDecimal amount, LocalDate paymentDate,
            PaymentMethod method, UUID accountId, String reference, String notes, long invoiceVersion,
            UUID idempotencyKey) {
        this(companyId, invoiceId, amount, paymentDate, method, accountId, reference, notes, invoiceVersion,
            idempotencyKey, null, null);
    }

    public BigDecimal withheld() {
        return isrWithheld.add(itbisWithheld);
    }

    /** The customer only handed over the certificate of what they withheld: no money comes in, so there is no method or account. */
    public boolean onlyWithheld() {
        return amount != null && withheld().signum() > 0 && withheld().compareTo(amount) == 0;
    }

    /** No amount, reference or notes. */
    @Override
    public String toString() {
        return "RegisterPaymentCommand[companyId=" + companyId + ", invoiceId=" + invoiceId + ", method=" + method + "]";
    }
}
