package com.sanigest.billing.dtos.command;

import com.sanigest.billing.enums.type.PaymentMethod;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Register collection with its form already validated ({@code CashPolicy}). The service checks the balance, the
 * excess over the cash and the versions with the shift and the invoice locked.
 */
public record RegisterCollectionCommand(long companyId, UUID sessionId, UUID invoiceId, long invoiceVersion,
        List<Tender> tenders, String notes, long sessionVersion, UUID idempotencyKey) {

    public record Tender(PaymentMethod method, UUID accountId, BigDecimal amount, String reference) {}

    /** No amounts, references or notes. */
    @Override
    public String toString() {
        return "RegisterCollectionCommand[companyId=" + companyId + ", sessionId=" + sessionId + ", invoiceId="
            + invoiceId + "]";
    }
}
