package com.sanigest.contract.company.event;

import com.sanigest.messaging.kafka.contract.DomainEvent;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/**
 * Email notice about a company's subscription to SaniGest: expiries, payments and declines (docs/subscriptions.md).
 *
 * <p>It is published to {@value #DEFAULT_TOPIC} with the company's id as the partition key. Company Service decides when
 * each notice is due and records it only once; Notification Service only turns it into an email. It carries a snapshot
 * with personal data (name and email): it is not logged.
 */
public record SubscriptionNoticeEvent(
    UUID eventId,
    String eventType,
    int eventVersion,
    Instant occurredAt,
    String aggregateType,
    String aggregateId,
    Data data
) implements DomainEvent {

    public static final String EVENT_TYPE = "company.subscription.notice";
    public static final int EVENT_VERSION = 1;
    public static final String AGGREGATE_TYPE = "COMPANY_SUBSCRIPTION";
    public static final String DEFAULT_TOPIC = "company.subscription-notifications.v1";

    /** What is announced and which date {@link Data#date} carries. */
    public enum Kind {
        /** The trial ends soon; date: its end. */
        TRIAL_ENDING,
        /** The trial ended and the grace period started; date: end of the grace period. */
        TRIAL_ENDED,
        /** The paid period ends soon and will not be renewed; date: its end. */
        PLAN_ENDING,
        /** The company became read-only; date: since when. */
        READ_ONLY,
        /** Approved charge: first payment, plan change or renewal; date: next renewal. */
        PAYMENT_APPROVED,
        /** Declined renewal; date: end of the grace period. */
        RENEWAL_DECLINED,
        /** Message from the company to SaniGest: the recipient is SaniGest; date: when it was written. */
        SUPPORT_REQUEST
    }

    /**
     * @param plan          {@code BASIC} or {@code PRO}
     * @param amount        decimal text with two decimals, in DOP; only in payments and declines
     * @param card          brand and last four digits; only in payments and declines
     * @param declineReason reason suitable for display; only in declines
     * @param message       what the company wrote, with line breaks; only in {@link Kind#SUPPORT_REQUEST}
     * @param replyTo       email of whoever wrote it; only in {@link Kind#SUPPORT_REQUEST}
     * @param language      language of the email ({@code es-DO}, {@code en-US}): that of the company's settings;
     *                      {@code null} in {@link Kind#SUPPORT_REQUEST} and in events from before this field
     */
    public record Data(long companyId, Kind kind, String companyName, String recipientEmail, String plan, Instant date,
                       String amount, String card, String declineReason, String message, String replyTo,
                       String language) {
        public Data {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(companyName, "companyName");
            Objects.requireNonNull(recipientEmail, "recipientEmail");
            Objects.requireNonNull(plan, "plan");
            Objects.requireNonNull(date, "date");
        }

        /** No language: Notification Service's default. */
        public Data(long companyId, Kind kind, String companyName, String recipientEmail, String plan, Instant date,
                    String amount, String card, String declineReason, String message, String replyTo) {
            this(companyId, kind, companyName, recipientEmail, plan, date, amount, card, declineReason, message, replyTo, null);
        }

        /** Notice for the company. */
        public Data(long companyId, Kind kind, String companyName, String recipientEmail, String plan, Instant date,
                    String amount, String card, String declineReason) {
            this(companyId, kind, companyName, recipientEmail, plan, date, amount, card, declineReason, null, null, null);
        }

        /** No names, emails, amounts or messages. */
        @Override
        public String toString() {
            return "Data[companyId=" + companyId + ", kind=" + kind + "]";
        }
    }

    public SubscriptionNoticeEvent {
        Objects.requireNonNull(eventId, "eventId");
        Objects.requireNonNull(eventType, "eventType");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(aggregateType, "aggregateType");
        Objects.requireNonNull(aggregateId, "aggregateId");
        Objects.requireNonNull(data, "data");
    }

    public static SubscriptionNoticeEvent of(UUID eventId, Instant occurredAt, Data data) {
        return new SubscriptionNoticeEvent(eventId, EVENT_TYPE, EVENT_VERSION, occurredAt, AGGREGATE_TYPE,
            Long.toString(data.companyId()), data);
    }

    @Override
    public String id() {
        return eventId.toString();
    }

    /** No personal data. */
    @Override
    public String toString() {
        return "SubscriptionNoticeEvent[eventId=" + eventId + ", data=" + data + "]";
    }
}
