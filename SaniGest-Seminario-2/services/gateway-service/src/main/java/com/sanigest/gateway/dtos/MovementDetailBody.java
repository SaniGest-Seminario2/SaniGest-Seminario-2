package com.sanigest.gateway.dtos;

import java.time.Instant;

/**
 * Detail of a movement: its row plus account, third party and auditing. {@code account} is {@code null} in what was
 * recorded before the account was requested; {@code sourceId} is the invoice or the purchase ({@code null} if it is
 * manual); {@code createdBy}, a name ({@code null} in cash sales and purchases). The voiding data and {@code support} are
 * {@code null} if there are none.
 */
public record MovementDetailBody(String id, String number, String date, String concept, String category, String type,
        String origin, String method, String amount, boolean voided, MoneyAccountBody.Ref account,
        MoneyAccountBody.Ref destinationAccount, String party, String reference, String notes, String sourceId,
        String createdBy, Instant createdAt, String voidReason, String voidedBy, Instant voidedAt, Support support) {

    /** The file's data; the content is downloaded separately. */
    public record Support(String fileName, String contentType, int size, String uploadedBy, Instant uploadedAt) {}
}
