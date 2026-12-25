package com.sanigest.notification.validation;

import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.notification.config.NotificationKafkaProperties;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.EventFingerprint;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Interpreta y valida {@code billing.invoice.issued} v1 ({@link InvoiceIssuedEvent}) tal como lo publica Billing
 * Service. Mismas reglas de lectura segura que {@link EventValidator} (árbol JSON, campo a campo, límites), del que
 * reutiliza el parser y los lectores.
 * <p>
 * Los opcionales ({@code ncf}, {@code dueDate}, {@code companyEmail}, {@code invoiceFooter}) pueden faltar o ser
 * {@code null}; en el fingerprint cuentan como texto vacío.
 */
@Component
public class InvoiceIssuedEventValidator implements IncomingEventValidator {

    /** Servicio de origen del contrato (no se toma del mensaje). */
    public static final String SOURCE_SERVICE = "billing-service";

    /**
     * Canonicalización v1 del fingerprint. Campos, en orden: eventId, eventType, eventVersion, occurredAt,
     * aggregateType, aggregateId y los de {@code data} en el orden del contrato.
     */
    public static final String FINGERPRINT_LABEL = "sanigest:inbox:billing.invoice.issued.v1:fingerprint:v1";

    static final int NAME_MAX = 200;
    static final int FOOTER_MAX = 500;
    private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,15}\\.[0-9]{2}");
    private static final Pattern DOCUMENT = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private final EventValidator reader;

    @Autowired
    public InvoiceIssuedEventValidator(NotificationKafkaProperties properties) {
        this(properties.consumer().maxMessageBytes());
    }

    public InvoiceIssuedEventValidator(int maxMessageBytes) {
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
        if (!InvoiceIssuedEvent.EVENT_TYPE.equals(eventType)) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_TYPE", eventId);
        }
        int eventVersion = EventValidator.integer(root, "eventVersion", eventId);
        if (eventVersion != InvoiceIssuedEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = EventValidator.instant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = EventValidator.string(root, "aggregateType", "aggregateType", 100, eventId);
        String aggregateId = EventValidator.string(root, "aggregateId", "aggregateId", 100, eventId);

        JsonNode data = EventValidator.object(root, "data", "data", eventId);
        UUID invoiceId = EventValidator.uuid(data, "invoiceId", "data.invoiceId", eventId);
        long companyId = EventValidator.longValue(data, "companyId", "data.companyId", eventId);
        String number = text(data, "number", 40, eventId);
        String ncf = optional(data, "ncf", 40, eventId);
        String issueDate = text(data, "issueDate", 10, eventId);
        String dueDate = optional(data, "dueDate", 10, eventId);
        String paymentCondition = text(data, "paymentCondition", 20, eventId);
        String subtotal = text(data, "subtotal", 20, eventId);
        String discount = text(data, "discount", 20, eventId);
        String itbis = text(data, "itbis", 20, eventId);
        String total = text(data, "total", 20, eventId);
        String customerName = text(data, "customerName", 1000, eventId);
        String recipientEmail = text(data, "recipientEmail", 1000, eventId);
        String companyName = text(data, "companyName", 1000, eventId);
        String companyEmail = optional(data, "companyEmail", 1000, eventId);
        String invoiceFooter = optional(data, "invoiceFooter", 2000, eventId);

        String fingerprint = EventFingerprint.of(FINGERPRINT_LABEL, Arrays.asList(
            eventId.toString(), eventType, Integer.toString(eventVersion), EventValidator.iso(occurredAt), aggregateType,
            aggregateId, invoiceId.toString(), Long.toString(companyId), number, empty(ncf), issueDate, empty(dueDate),
            paymentCondition, subtotal, discount, itbis, total, customerName, recipientEmail, companyName,
            empty(companyEmail), empty(invoiceFooter)));
        var identified = new InvalidEventException.Identified(eventId, eventType, eventVersion, occurredAt,
            SOURCE_SERVICE, aggregateType, aggregateId, fingerprint);

        if (!InvoiceIssuedEvent.AGGREGATE_TYPE.equals(aggregateType)) {
            throw new InvalidEventException("INVALID_AGGREGATE_TYPE", identified);
        }
        if (!aggregateId.equalsIgnoreCase(invoiceId.toString())) {
            throw new InvalidEventException("AGGREGATE_ID_MISMATCH", identified);
        }
        if (companyId <= 0) {
            throw new InvalidEventException("INVALID_COMPANY_ID", identified);
        }
        if (!DOCUMENT.matcher(number).matches() || (ncf != null && !DOCUMENT.matcher(ncf).matches())) {
            throw new InvalidEventException("INVALID_DOCUMENT_NUMBER", identified);
        }
        LocalDate issued = date(issueDate, identified);
        if (dueDate != null && date(dueDate, identified).isBefore(issued)) {
            throw new InvalidEventException("INVALID_DUE_DATE", identified);
        }
        InvoiceIssuedEvent.PaymentCondition condition;
        try {
            condition = InvoiceIssuedEvent.PaymentCondition.valueOf(paymentCondition);
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("INVALID_PAYMENT_CONDITION", identified);
        }
        for (String amount : List.of(subtotal, discount, itbis, total)) {
            if (!AMOUNT.matcher(amount).matches()) {
                throw new InvalidEventException("INVALID_AMOUNT", identified);
            }
        }
        if (!name(customerName, NAME_MAX) || !name(companyName, NAME_MAX)) {
            throw new InvalidEventException("INVALID_NAME", identified);
        }
        if (invoiceFooter != null && !name(invoiceFooter, FOOTER_MAX)) {
            throw new InvalidEventException("INVALID_FOOTER", identified);
        }
        try {
            RecipientPolicy.normalize(NotificationChannel.EMAIL, recipientEmail);
            if (companyEmail != null) {
                RecipientPolicy.normalize(NotificationChannel.EMAIL, companyEmail);
            }
        } catch (IllegalArgumentException e) {
            throw new InvalidEventException("INVALID_RECIPIENT", identified);
        }

        var event = new InvoiceIssuedEvent(eventId, eventType, eventVersion, occurredAt, aggregateType, aggregateId,
            new InvoiceIssuedEvent.Data(invoiceId, companyId, number, ncf, issueDate, dueDate, condition, subtotal,
                discount, itbis, total, customerName, recipientEmail, companyName, companyEmail, invoiceFooter));
        return new ValidatedEvent(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE, aggregateType,
            aggregateId, fingerprint, event);
    }

    private static String text(JsonNode data, String name, int max, UUID eventId) {
        return EventValidator.string(data, name, "data." + name, max, eventId);
    }

    private static String optional(JsonNode data, String name, int max, UUID eventId) {
        JsonNode node = data.get(name);
        if (node == null || node.isNull()) {
            return null;
        }
        String value = text(data, name, max, eventId);
        return value.isBlank() ? null : value;
    }

    private static LocalDate date(String text, InvalidEventException.Identified identified) {
        try {
            return LocalDate.parse(text);
        } catch (DateTimeParseException e) {
            throw new InvalidEventException("INVALID_DATE", identified);
        }
    }

    private static boolean name(String value, int max) {
        return !value.isBlank() && value.length() <= max && !CONTROL.matcher(value).find();
    }

    private static String empty(String value) {
        return Objects.requireNonNullElse(value, "");
    }
}
