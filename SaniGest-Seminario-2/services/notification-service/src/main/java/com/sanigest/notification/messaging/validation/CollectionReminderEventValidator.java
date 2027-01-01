package com.sanigest.notification.messaging.validation;

import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.notification.config.properties.NotificationKafkaProperties;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.EventFingerprint;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Parses and validates {@code billing.collection.reminder} v1 ({@link CollectionReminderEvent}), with the same safe reading
 * rules as {@link EventValidator}. The optional ones ({@code companyEmail}, {@code companyTaxId}) may be missing or
 * {@code null}; in the fingerprint they count as empty text.
 */
@Component
public class CollectionReminderEventValidator implements IncomingEventValidator {

    /** The contract's source service (it is not taken from the message). */
    public static final String SOURCE_SERVICE = "billing-service";
    public static final String FINGERPRINT_LABEL = "sanigest:inbox:billing.collection.reminder.v1:fingerprint:v1";

    private static final Pattern AMOUNT = Pattern.compile("[0-9]{1,15}\\.[0-9]{2}");
    private static final Pattern TAX_ID = Pattern.compile("[0-9]{9}|[0-9]{11}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");
    private static final int NAME_MAX = 200;
    private static final int NUMBER_MAX = 40;

    private final EventValidator reader;

    public CollectionReminderEventValidator(NotificationKafkaProperties properties) {
        this.reader = new EventValidator(properties.consumer().maxMessageBytes());
    }

    @Override
    public ValidatedEvent validate(String value, String eventIdHeader) {
        JsonNode root = reader.parse(value);
        UUID eventId = EventValidator.eventId(root);
        if (eventIdHeader != null && !eventIdHeader.strip().equalsIgnoreCase(eventId.toString())) {
            throw new InvalidEventException("EVENT_ID_HEADER_MISMATCH", eventId);
        }
        String eventType = EventValidator.requireString(root, "eventType", "eventType", 150, eventId);
        if (!CollectionReminderEvent.EVENT_TYPE.equals(eventType)) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_TYPE", eventId);
        }
        int eventVersion = EventValidator.requireInteger(root, "eventVersion", eventId);
        if (eventVersion != CollectionReminderEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = EventValidator.requireInstant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = EventValidator.requireString(root, "aggregateType", "aggregateType", 100, eventId);
        String aggregateId = EventValidator.requireString(root, "aggregateId", "aggregateId", 100, eventId);

        JsonNode data = EventValidator.requireObject(root, "data", "data", eventId);
        UUID invoiceId = EventValidator.requireUuid(data, "invoiceId", "data.invoiceId", eventId);
        long companyId = EventValidator.longValue(data, "companyId", "data.companyId", eventId);
        String sentOn = requireText(data, "sentOn", 10, eventId);
        String customerName = requireText(data, "customerName", 1000, eventId);
        String recipientEmail = requireText(data, "recipientEmail", 1000, eventId);
        String companyName = requireText(data, "companyName", 1000, eventId);
        String companyEmail = optionalText(data, "companyEmail", 1000, eventId);
        String companyTaxId = optionalText(data, "companyTaxId", 11, eventId);
        String total = requireText(data, "total", 20, eventId);
        String language = EventValidator.requireLanguage(data, eventId);
        var documents = requireDocuments(data, eventId);

        var canonical = new ArrayList<>(List.of(eventId.toString(), eventType, Integer.toString(eventVersion),
            EventValidator.toIsoText(occurredAt), aggregateType, aggregateId, invoiceId.toString(),
            Long.toString(companyId), sentOn,
            customerName, recipientEmail, companyName, companyEmail == null ? "" : companyEmail,
            companyTaxId == null ? "" : companyTaxId, total));
        documents.forEach(document -> canonical.addAll(List.of(document.number(), document.dueDate(),
            document.balance())));
        if (language != null) canonical.add("language=" + language);
        String fingerprint = EventFingerprint.of(FINGERPRINT_LABEL, canonical);
        var identified = new InvalidEventException.Identified(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE,
            aggregateType, aggregateId, fingerprint);

        require(CollectionReminderEvent.AGGREGATE_TYPE.equals(aggregateType), "INVALID_AGGREGATE_TYPE", identified);
        require(aggregateId.equalsIgnoreCase(invoiceId.toString()), "AGGREGATE_ID_MISMATCH", identified);
        require(companyId > 0, "INVALID_COMPANY_ID", identified);
        require(isDate(sentOn), "INVALID_DATE", identified);
        require(isName(customerName, NAME_MAX) && isName(companyName, NAME_MAX), "INVALID_NAME", identified);
        require(companyTaxId == null || TAX_ID.matcher(companyTaxId).matches(), "INVALID_TAX_ID", identified);
        require(AMOUNT.matcher(total).matches(), "INVALID_AMOUNT", identified);
        for (var document : documents) {
            require(isName(document.number(), NUMBER_MAX), "INVALID_DOCUMENT_NUMBER", identified);
            require(isDate(document.dueDate()), "INVALID_DATE", identified);
            require(AMOUNT.matcher(document.balance()).matches(), "INVALID_AMOUNT", identified);
        }
        require(isEmail(recipientEmail) && (companyEmail == null || isEmail(companyEmail)), "INVALID_RECIPIENT", identified);

        var event = new CollectionReminderEvent(eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId,
            new CollectionReminderEvent.Data(invoiceId, companyId, sentOn, customerName, recipientEmail, companyName,
                companyEmail, companyTaxId, documents, total, language));
        return new ValidatedEvent(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE, aggregateType, aggregateId,
            fingerprint, event);
    }

    private static List<CollectionReminderEvent.Document> requireDocuments(JsonNode data, UUID eventId) {
        JsonNode node = data.get("documents");
        if (node == null || !node.isArray() || node.isEmpty() || node.size() > CollectionReminderEvent.MAX_DOCUMENTS) {
            throw new InvalidEventException("INVALID_DOCUMENTS", eventId);
        }
        var documents = new ArrayList<CollectionReminderEvent.Document>();
        for (JsonNode item : node) {
            if (!item.isObject()) throw new InvalidEventException("INVALID_DOCUMENTS", eventId);
            documents.add(new CollectionReminderEvent.Document(requireText(item, "number", 100, eventId),
                requireText(item, "dueDate", 10, eventId), requireText(item, "balance", 20, eventId)));
        }
        return documents;
    }

    private static void require(boolean valid, String code, InvalidEventException.Identified identified) {
        if (!valid) throw new InvalidEventException(code, identified);
    }

    private static String requireText(JsonNode data, String name, int max, UUID eventId) {
        return EventValidator.requireString(data, name, "data." + name, max, eventId);
    }

    private static String optionalText(JsonNode data, String name, int max, UUID eventId) {
        JsonNode node = data.get(name);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = requireText(data, name, max, eventId);
        return value.isBlank() ? null : value;
    }

    private static boolean isDate(String text) {
        try {
            LocalDate.parse(text);
            return true;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private static boolean isName(String value, int max) {
        return !value.isBlank() && value.length() <= max && !CONTROL.matcher(value).find();
    }

    private static boolean isEmail(String value) {
        try {
            RecipientPolicy.normalize(NotificationChannel.EMAIL, value);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }
}
