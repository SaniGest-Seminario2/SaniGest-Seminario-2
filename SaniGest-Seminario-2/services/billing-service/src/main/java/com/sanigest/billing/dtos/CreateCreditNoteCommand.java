package com.sanigest.billing.dtos;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Credit note being issued. Idempotent: the same key in the company is the same note.
 *
 * @param invoiceVersion that of the last record read: if it changed, the balance or what was already
 * credited may differ
 * @param restock        whether the products return to inventory
 * @param refund how what was already collected is refunded; {@link CashPayment#NONE} if it only lowers the
 * balance
 */
public record CreateCreditNoteCommand(long companyId, UUID invoiceId, long invoiceVersion, String reason, boolean restock,
        List<Line> lines, CashPayment refund, UUID idempotencyKey) {

    /** @param invoiceLine position of the line on the invoice, from 0 */
    public record Line(int invoiceLine, BigDecimal quantity) {}

    public CreateCreditNoteCommand {
        lines = List.copyOf(lines);
    }

    /** Without the reason or the quantities. */
    @Override
    public String toString() {
        return "CreateCreditNoteCommand[companyId=" + companyId + ", invoiceId=" + invoiceId + "]";
    }
}
