package com.sanigest.gateway.dtos;

import java.time.Instant;
import java.util.List;

/** The shift's record: its fields plus the collections, the cash sales and the cash refunds, from most recent to oldest. */
public record CashSessionDetailBody(String id, String number, String cashierId, String openedBy, Instant openedAt,
        Instant expiresAt, boolean expired, String openingFloat, String status, long version, CashSessionTotalsBody totals, String countedCash,
        String difference, Instant closedAt, String closedBy, String notes, List<CashCollectionBody> collections,
        List<Document> sales, List<Document> refunds) {

    /** {@code number}: invoice, or credit note on {@code invoiceId}. */
    public record Document(String invoiceId, String number, String customerName, String amount) {}
}
