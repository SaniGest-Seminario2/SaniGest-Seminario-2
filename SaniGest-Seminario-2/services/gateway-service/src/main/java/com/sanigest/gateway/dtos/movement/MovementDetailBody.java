package com.sanigest.gateway.dtos.movement;

import com.sanigest.contract.billing.v1.MovementCategory;
import com.sanigest.contract.billing.v1.MovementConcept;
import com.sanigest.contract.billing.v1.MovementOrigin;
import com.sanigest.contract.billing.v1.MovementTaxType;
import com.sanigest.contract.billing.v1.MovementType;
import com.sanigest.contract.billing.v1.PaymentMethod;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/**
 * Detail of a movement: its row plus account, third party and auditing. {@code account} is {@code null} in what was
 * recorded before the account was requested; {@code sourceId} is the invoice or the purchase ({@code null} if it is
 * manual); {@code createdBy}, a name ({@code null} in cash sales and purchases). The voiding data and {@code support} are
 * {@code null} if there are none. {@code taxType} is only in a tax payment, and {@code null} if it was recorded before it was
 * requested.
 */
public record MovementDetailBody(
    String id,
    String number,
    String date,
    @Nullable String concept,
    @AllowedValues(of = MovementConcept.class) @Nullable String conceptCode,
    @Nullable String sourceNumber,
    @AllowedValues(of = MovementCategory.class) @Nullable String category,
    @AllowedValues(of = MovementType.class) String type,
    @AllowedValues(of = MovementOrigin.class) String origin,
    @AllowedValues(of = PaymentMethod.class) @Nullable String method,
    String amount,
    boolean voided,
    MoneyAccountBody.@Nullable Ref account,
    MoneyAccountBody.@Nullable Ref destinationAccount,
    @Nullable String party,
    @Nullable String reference,
    @Nullable String notes,
    @Nullable String sourceId,
    @Nullable String createdBy,
    Instant createdAt,
    @Nullable String voidReason,
    @Nullable String voidedBy,
    @Nullable Instant voidedAt,
    @Nullable Support support,
    @AllowedValues(of = MovementTaxType.class) @Nullable String taxType
) {

    /** The file's data; the content is downloaded separately. */
    public record Support(String fileName, String contentType, int size, String uploadedBy, Instant uploadedAt) {}
}
