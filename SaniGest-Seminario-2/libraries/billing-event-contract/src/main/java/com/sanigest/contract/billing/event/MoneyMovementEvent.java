package com.sanigest.contract.billing.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Money movement recorded by hand ({@code MOV-000001}), or its voiding. Billing Service publishes them for accounting. A
 * movement is not edited and can only be voided once, so it produces one event of each type at most.
 *
 * <p>Only the manual ones: collections, cash sales, refunds and supplier payments already travel in their own events.
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company as the partition key: the voiding arrives after the movement.
 * The {@code eventId} is derived from the type and the movement ({@link #eventIdFor}) and the consumer deduplicates by it.
 *
 * <p>No free text: neither the concept, the third party, the bank reference, the notes nor the reason of the voiding go. Dates
 * {@code yyyy-MM-dd} and amounts as decimal text with two decimals.
 */
public record MoneyMovementEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String RECORDED_EVENT_TYPE = "billing.money-movement.recorded";
    public static final String VOIDED_EVENT_TYPE = "billing.money-movement.voided";
    public static final int EVENT_VERSION = 1;
    public static final String AGGREGATE_TYPE = "MONEY_MOVEMENT";
    public static final String DEFAULT_TOPIC = "billing.money-movements.v1";

    public enum Type { INCOME, EXPENSE, INTERNAL_TRANSFER }

    /** Which debt with the tax authority or the social security a tax payment settles. */
    public enum TaxType { ITBIS, IR17, IR3, TSS, ISR, OTHER }

    /**
     * The same in both types: whoever receives a voiding can undo the movement without having seen it.
     *
     * @param category             code of what the money was for; {@code null} in an internal transfer
     * @param accountId            account that received it in an income, or that it came out of
     * @param destinationAccountId only in an internal transfer
     * @param method               {@code null} in an internal transfer
     * @param createdBy            user who recorded the movement
     * @param taxType              only when {@code category} is {@code TAX_PAYMENT}; {@code null} if the movement was recorded
     *                             before it was requested
     */
    public record Data(
        UUID movementId,
        long companyId,
        String number,
        Type type,
        String category,
        String date,
        String amount,
        UUID accountId,
        UUID destinationAccountId,
        SaleRecordedEvent.PaymentMethod method,
        UUID createdBy,
        TaxType taxType
    ) {
        public Data {
            Objects.requireNonNull(movementId, "movementId");
            Objects.requireNonNull(number, "number");
            Objects.requireNonNull(type, "type");
            Objects.requireNonNull(date, "date");
            Objects.requireNonNull(amount, "amount");
            Objects.requireNonNull(accountId, "accountId");
            Objects.requireNonNull(createdBy, "createdBy");
            if (companyId <= 0) {
                throw new IllegalArgumentException("companyId must be positive");
            }
        }
    }

    public MoneyMovementEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static MoneyMovementEvent recorded(Instant occurredAt, Data data) {
        return of(RECORDED_EVENT_TYPE, occurredAt, data);
    }

    public static MoneyMovementEvent voided(Instant occurredAt, Data data) {
        return of(VOIDED_EVENT_TYPE, occurredAt, data);
    }

    private static MoneyMovementEvent of(String eventType, Instant occurredAt, Data data) {
        return new MoneyMovementEvent(eventIdFor(eventType, data.movementId()), eventType, EVENT_VERSION, occurredAt,
            AGGREGATE_TYPE, data.movementId().toString(), data);
    }

    /** Stable identifier: the same type of the same movement always produces the same id. */
    public static UUID eventIdFor(String eventType, UUID movementId) {
        return UUID.nameUUIDFromBytes((eventType + ".v" + EVENT_VERSION + ":" + movementId).getBytes(StandardCharsets.UTF_8));
    }

    /** Partition key: the company. */
    public String partitionKey() {
        return Long.toString(data.companyId());
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    @Override
    public String toString() {
        return "MoneyMovementEvent[eventId=" + eventId + ", eventType=" + eventType + ", aggregateId=" + aggregateId + "]";
    }
}
