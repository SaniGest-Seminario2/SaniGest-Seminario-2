package com.sanigest.gateway.dtos.cash;

import com.sanigest.contract.billing.v1.CashSessionStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;
import java.util.List;

import org.jspecify.annotations.Nullable;

/** The shift's record: its fields plus the collections, the cash sales and the cash refunds, from most recent to oldest. */
public record CashSessionDetailBody(
    String id,
    String number,
    String cashierId,
    String openedBy,
    Instant openedAt,
    @Nullable Instant expiresAt,
    boolean expired,
    String openingFloat,
    @AllowedValues(of = CashSessionStatus.class) String status,
    long version,
    CashSessionTotalsBody totals,
    @Nullable String countedCash,
    @Nullable String difference,
    @Nullable Instant closedAt,
    @Nullable String closedBy,
    @Nullable String notes,
    List<CashCollectionBody> collections,
    List<Document> sales,
    List<Document> refunds
) {

    /** {@code number}: invoice, or credit note on {@code invoiceId}. */
    public record Document(String invoiceId, String number, String customerName, String amount) {}
}
