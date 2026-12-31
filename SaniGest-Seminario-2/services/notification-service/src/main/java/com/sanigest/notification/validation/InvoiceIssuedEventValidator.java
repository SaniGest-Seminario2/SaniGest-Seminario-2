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
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;

/**
 * Parses and validates {@code billing.invoice.issued} v1 ({@link InvoiceIssuedEvent}) exactly as Billing Service publishes it.
 * Same safe reading rules as {@link EventValidator} (JSON tree, field by field, limits), whose parser and readers it reuses.
 * <p>
 * The optional ones ({@code ncf}, {@code dueDate}, {@code companyEmail}, {@code invoiceFooter}) may be missing or {@code null};
 * in the fingerprint they count as empty text. {@code companyTaxId}, {@code electronic} and {@code addedTaxes} were added
 * later: they enter the fingerprint only if they come, so that of earlier events does not change.
 */
@Component
public class InvoiceIssuedEventValidator implements IncomingEventValidator {

    /** The contract's source service (it is not taken from the message). */
    public static final String SOURCE_SERVICE = "billing-service";

    /**
     * Canonicalization v1 of the fingerprint. Fields, in order: eventId, eventType, eventVersion,
     * occurredAt, aggregateType, aggregateId and those of {@code data} in the contract's order.
     */
    public static final String FINGERPRINT_LABEL = "sanigest:inbox:billing.invoice.issued.v1:fingerprint:v1";

    static final int NAME_MAX = 200;
    static final int FOOTER_MAX = 500;
    private static final Pattern AMOUNT = Pattern.compile("-?[0-9]{1,15}\\.[0-9]{2}");
    private static final Pattern DOCUMENT = Pattern.compile("[A-Za-z0-9-]{1,40}");
    private static final Pattern TAX_ID = Pattern.compile("[0-9]{9}|[0-9]{11}");
    private static final Pattern SECURITY_CODE = Pattern.compile("[\\x21-\\x7E]+");
    private static final Pattern QR_URL = Pattern.compile("https://[\\x21-\\x7E]+");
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

        String companyTaxId = optional(data, "companyTaxId", 11, eventId);
        InvoiceIssuedEvent.Electronic electronic = electronic(data, eventId);
        String addedTaxes = optional(data, "addedTaxes", 20, eventId);
        String language = EventValidator.language(data, eventId);

        var canonical = new ArrayList<>(Arrays.asList(
            eventId.toString(), eventType, Integer.toString(eventVersion), EventValidator.iso(occurredAt), aggregateType,
            aggregateId, invoiceId.toString(), Long.toString(companyId), number, empty(ncf), issueDate, empty(dueDate),
            paymentCondition, subtotal, discount, itbis, total, customerName, recipientEmail, companyName,
            empty(companyEmail), empty(invoiceFooter)));
        if (companyTaxId != null || electronic != null) {
            canonical.add(empty(companyTaxId));
        }
        if (electronic != null) {
            canonical.addAll(List.of(empty(electronic.securityCode()), empty(electronic.qrUrl()),
                electronic.signedAt() == null ? "" : EventValidator.iso(electronic.signedAt()),
                Boolean.toString(electronic.simulated())));
        }
        if (addedTaxes != null) {
            canonical.add("addedTaxes=" + addedTaxes);
        }
        if (language != null) {
            canonical.add("language=" + language);
        }
        String fingerprint = EventFingerprint.of(FINGERPRINT_LABEL, canonical);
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
        if (companyTaxId != null && !TAX_ID.matcher(companyTaxId).matches()) {
            throw new InvalidEventException("INVALID_TAX_ID", identified);
        }
        if (electronic != null && (electronic.qrUrl() != null && !QR_URL.matcher(electronic.qrUrl()).matches()
                || electronic.securityCode() != null && !SECURITY_CODE.matcher(electronic.securityCode()).matches())) {
            throw new InvalidEventException("INVALID_ELECTRONIC_SEAL", identified);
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
        if (addedTaxes != null && !AMOUNT.matcher(addedTaxes).matches()) {
            throw new InvalidEventException("INVALID_AMOUNT", identified);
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
                discount, itbis, total, customerName, recipientEmail, companyName, companyEmail, invoiceFooter,
                companyTaxId, electronic, addedTaxes, language));
        return new ValidatedEvent(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE, aggregateType,
            aggregateId, fingerprint, event);
    }

    private static InvoiceIssuedEvent.Electronic electronic(JsonNode data, UUID eventId) {
        JsonNode node = data.get("electronic");
        if (node == null || node.isNull()) {
            return null;
        }
        JsonNode seal = EventValidator.object(data, "electronic", "data.electronic", eventId);
        JsonNode simulated = seal.get("simulated");
        if (simulated == null || !simulated.isBoolean()) {
            throw new InvalidEventException("INVALID_ELECTRONIC_SEAL", eventId);
        }
        JsonNode signedAt = seal.get("signedAt");
        return new InvoiceIssuedEvent.Electronic(optional(seal, "securityCode", 20, eventId),
            optional(seal, "qrUrl", 1000, eventId), signedAt == null || signedAt.isNull() ? null
                : EventValidator.instant(seal, "signedAt", "data.electronic.signedAt", eventId),
            simulated.booleanValue());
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
