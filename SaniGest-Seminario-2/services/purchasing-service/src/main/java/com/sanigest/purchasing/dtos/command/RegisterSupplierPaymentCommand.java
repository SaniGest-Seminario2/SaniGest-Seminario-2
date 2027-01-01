package com.sanigest.purchasing.dtos.command;

import com.sanigest.purchasing.enums.type.SupplierPaymentMethod;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * {@code amount} is what lowers the balance; the money that goes out is that amount minus what was withheld. Payment already validated in its form ({@code SupplierPaymentPolicy}). The service
 * checks balance, dates and version.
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

    /** Without withholdings. */
    public RegisterSupplierPaymentCommand(long companyId, UUID purchaseId, BigDecimal amount, LocalDate paymentDate,
            SupplierPaymentMethod method, UUID accountId, String reference, String notes, long purchaseVersion,
            UUID idempotencyKey) {
        this(companyId, purchaseId, amount, paymentDate, method, accountId, reference, notes, purchaseVersion,
            idempotencyKey, WithholdingCommand.NONE);
    }

    /** No amount, reference or notes. */
    @Override
    public String toString() {
        return "RegisterSupplierPaymentCommand[companyId=" + companyId + ", purchaseId=" + purchaseId + ", method="
            + method + "]";
    }
}
