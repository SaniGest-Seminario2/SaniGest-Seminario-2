package com.sanigest.notification.validation;

import com.sanigest.contract.company.event.SubscriptionNoticeEvent;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;
import com.sanigest.notification.config.NotificationKafkaProperties;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.EventFingerprint;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Parses and validates {@code company.subscription.notice} v1 ({@link SubscriptionNoticeEvent}) with the same safe
 * reading rules as {@link EventValidator}.
 */
@Component
public class SubscriptionNoticeEventValidator implements IncomingEventValidator {

    /** The contract's source service (it is not taken from the message). */
    public static final String SOURCE_SERVICE = "company-service";
    public static final String FINGERPRINT_LABEL = "sanigest:inbox:company.subscription.notice.v1:fingerprint:v1";

    static final int NAME_MAX = 150;
    private static final Pattern PLAN = Pattern.compile("BASIC|PRO");
    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,13}\\.[0-9]{2}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final Pattern CONTROL_EXCEPT_LINE = Pattern.compile("[\\p{Cntrl}&&[^\\n]]");

    private final EventValidator reader;

    @Autowired
    public SubscriptionNoticeEventValidator(NotificationKafkaProperties properties) {
        this(properties.consumer().maxMessageBytes());
    }

    public SubscriptionNoticeEventValidator(int maxMessageBytes) {
        this.reader = new EventValidator(maxMessageBytes);
    }

    @Override
    public ValidatedEvent validate(String value, String eventIdHeader) {
        JsonNode root = reader.parse(value);
        UUID eventId = EventValidator.eventId(root);
        if (eventIdHeader != null && !eventIdHeader.strip().equalsIgnoreCase(eventId.toString())) {
            throw new InvalidEventException("EVENT_ID_HEADER_MISMATCH", eventId);
        }
        String eventType = EventValidator.string(root, "eventType", "eventType", 150, eventId);
        if (!SubscriptionNoticeEvent.EVENT_TYPE.equals(eventType)) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_TYPE", eventId);
        }
        int eventVersion = EventValidator.integer(root, "eventVersion", eventId);
        if (eventVersion != SubscriptionNoticeEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = EventValidator.instant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = EventValidator.string(root, "aggregateType", "aggregateType", 100, eventId);
        String aggregateId = EventValidator.string(root, "aggregateId", "aggregateId", 100, eventId);

        JsonNode data = EventValidator.object(root, "data", "data", eventId);
        long companyId = EventValidator.longValue(data, "companyId", "data.companyId", eventId);
        String kindName = text(data, "kind", 30, eventId);
        String companyName = text(data, "companyName", 1000, eventId);
        String recipient = text(data, "recipientEmail", 1000, eventId);
        String plan = text(data, "plan", 20, eventId);
        Instant date = EventValidator.instant(data, "date", "data.date", eventId);
        String amount = optional(data, "amount", 20, eventId);
        String card = optional(data, "card", 100, eventId);
        String declineReason = optional(data, "declineReason", 200, eventId);

        String message = optional(data, "message", 1000, eventId);
        String replyTo = optional(data, "replyTo", 1000, eventId);
        String language = EventValidator.language(data, eventId);

        var fields = new ArrayList<>(List.of(eventId.toString(), eventType,
            Integer.toString(eventVersion), EventValidator.iso(occurredAt), aggregateType, aggregateId,
            Long.toString(companyId), kindName, companyName, recipient, plan, EventValidator.iso(date), empty(amount),
            empty(card), empty(declineReason)));
        // Only if they arrive: earlier notices keep their fingerprint.
        if (message != null || replyTo != null) {
            fields.addAll(List.of(empty(message), empty(replyTo)));
        }
        if (language != null) {
            fields.add(language);
        }
        String fingerprint = EventFingerprint.of(FINGERPRINT_LABEL, fields);
        var identified = new InvalidEventException.Identified(eventId, eventType, eventVersion, occurredAt,
            SOURCE_SERVICE, aggregateType, aggregateId, fingerprint);

        if (!SubscriptionNoticeEvent.AGGREGATE_TYPE.equals(aggregateType)) {
            throw new InvalidEventException("INVALID_AGGREGATE_TYPE", identified);
        }
        if (companyId <= 0) {
            throw new InvalidEventException("INVALID_COMPANY_ID", identified);
        }
        if (!aggregateId.equals(Long.toString(companyId))) {
            throw new InvalidEventException("AGGREGATE_ID_MISMATCH", identified);
        }
        Kind kind;
        try {
            kind = Kind.valueOf(kindName);
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("INVALID_KIND", identified);
        }
        if (!PLAN.matcher(plan).matches()) {
            throw new InvalidEventException("INVALID_PLAN", identified);
        }
        boolean payment = kind == Kind.PAYMENT_APPROVED || kind == Kind.RENEWAL_DECLINED;
        if (payment ? amount == null || !AMOUNT.matcher(amount).matches() : amount != null) {
            throw new InvalidEventException("INVALID_AMOUNT", identified);
        }
        if (companyName.isBlank() || companyName.length() > NAME_MAX || CONTROL.matcher(companyName).find()) {
            throw new InvalidEventException("INVALID_NAME", identified);
        }
        if (CONTROL.matcher(empty(card) + empty(declineReason)).find()) {
            throw new InvalidEventException("INVALID_DETAIL", identified);
        }
        boolean support = kind == Kind.SUPPORT_REQUEST;
        if (support ? message == null || message.isBlank() || CONTROL_EXCEPT_LINE.matcher(message).find() : message != null) {
            throw new InvalidEventException("INVALID_MESSAGE", identified);
        }
        if (support == (replyTo == null)) {
            throw new InvalidEventException("INVALID_REPLY_TO", identified);
        }
        requireEmail(recipient, "INVALID_RECIPIENT", identified);
        if (replyTo != null) {
            requireEmail(replyTo, "INVALID_REPLY_TO", identified);
        }

        var event = new SubscriptionNoticeEvent(eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId,
            new SubscriptionNoticeEvent.Data(companyId, kind, companyName, recipient, plan, date, amount, card,
                declineReason, message, replyTo, language));
        return new ValidatedEvent(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE, aggregateType,
            aggregateId, fingerprint, event);
    }

    private static void requireEmail(String value, String code, InvalidEventException.Identified identified) {
        try {
            RecipientPolicy.normalize(NotificationChannel.EMAIL, value);
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException(code, identified);
        }
    }

    private static String text(JsonNode data, String name, int max, UUID eventId) {
        return EventValidator.string(data, name, "data." + name, max, eventId);
    }

    private static String optional(JsonNode data, String name, int max, UUID eventId) {
        JsonNode node = data.get(name);
        return node == null || node.isNull() ? null : text(data, name, max, eventId);
    }

    private static String empty(String value) {
        return Objects.requireNonNullElse(value, "");
    }
}
