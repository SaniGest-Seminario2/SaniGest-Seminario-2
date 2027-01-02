package com.sanigest.notification.messaging.validation;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.notification.config.properties.NotificationKafkaProperties;
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.EventFingerprint;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadConstraints;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.core.exc.StreamConstraintsException;
import tools.jackson.core.json.JsonFactory;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parses and validates {@code company.invitation.created} v1 exactly as Company Service publishes it (contract
 * {@link CompanyInvitationCreatedEvent}, with {@code protectedToken} at the root) and
 * {@code company.invitation.closed} v1 ({@link CompanyInvitationClosedEvent}), which share topic and partition key.
 * <p>
 * <b>Safe deserialization:</b> a JSON tree is read and each field is extracted explicitly with its type; classes
 * indicated by the message are never instantiated (without polymorphic typing). Limits: message size, depth, length of
 * texts and numbers; duplicate keys and content after the object are rejected. Unknown fields are ignored (additive
 * evolution of the v1 contract) and are not part of the fingerprint.
 * <p>
 * Phases:
 * <ol>
 *   <li>Envelope and types: size, JSON, {@code eventId}, {@code event-id} header, supported type/version and all
 *       the fields with their type. A failure here is not identifiable: quarantine only.</li>
 *   <li>Fingerprint ({@link EventFingerprint}, canonicalization v1 documented in {@link #FINGERPRINT_LABEL}).</li>
 *   <li>Semantic rules: a failure is identifiable and is left as Inbox REJECTED.</li>
 * </ol>
 * The token's structure is validated (canonical Base64, lengths) but it is not decrypted: that does not prove its
 * authenticity, which will depend on the AES-GCM tag when decrypting.
 */
@Component
public class EventValidator implements IncomingEventValidator {

    /** The contract's source service (it is not taken from the message). */
    public static final String SOURCE_SERVICE = "company-service";

    /**
     * Label of the fingerprint's canonicalization v1. Fields, in order: eventId, eventType, eventVersion,
     * occurredAt, aggregateType, aggregateId, data.invitationId, data.companyId, data.companyName,
     * data.recipientEmail, data.role, data.invitedBy, data.expiresAt, protectedToken.algorithm,
     * protectedToken.keyId, protectedToken.nonce, protectedToken.ciphertext and, only if it arrives,
     * data.language.
     */
    public static final String FINGERPRINT_LABEL = "sanigest:inbox:company.invitation.created.v1:fingerprint:v1";

    /**
     * Canonicalization v1 of the fingerprint of {@code company.invitation.closed} v1. Fields, in order: eventId,
     * eventType, eventVersion, occurredAt, aggregateType, aggregateId, data.invitationId, data.companyId, data.reason.
     */
    public static final String CLOSED_FINGERPRINT_LABEL = "sanigest:inbox:company.invitation.closed.v1:fingerprint:v1";

    public static final int DEFAULT_MAX_MESSAGE_BYTES = 16 * 1024;
    static final int COMPANY_NAME_MAX = 150;
    static final int TAG_BYTES = InvitationTokenCipher.TAG_BITS / 8;
    static final int MAX_TOKEN_BYTES = 1024;

    private static final Pattern UUID_TEXT =
        Pattern.compile("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");
    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._:-]{1,100}");
    /** Form of a language tag. One without its own templates is sent in the default language. */
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2}-[A-Z]{2}");
    private static final Pattern CONTROL = Pattern.compile("\\p{Cntrl}");

    private final int maxMessageBytes;
    private final JsonMapper mapper;

    @Autowired
    public EventValidator(NotificationKafkaProperties properties) {
        this(properties.consumer().maxMessageBytes());
    }

    public EventValidator(int maxMessageBytes) {
        if (maxMessageBytes < 1024) {
            throw new IllegalArgumentException("maxMessageBytes must be at least 1024");
        }
        this.maxMessageBytes = maxMessageBytes;
        var constraints = StreamReadConstraints.builder()
            .maxNestingDepth(10)
            .maxStringLength(maxMessageBytes)
            .maxNumberLength(30)
            .maxDocumentLength(maxMessageBytes)
            .build();
        this.mapper = JsonMapper.builder(JsonFactory.builder().streamReadConstraints(constraints).build())
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    }

    /**
     * @param value         value of the Kafka record
     * @param eventIdHeader {@code event-id} header, if it exists; it must match {@code eventId}
     * @throws InvalidEventException if the message does not meet the contract (permanent error)
     */
    @Override
    public ValidatedEvent validate(String value, String eventIdHeader) {
        JsonNode root = parse(value);

        UUID eventId = eventId(root);
        if (eventIdHeader != null && !eventIdHeader.strip().equalsIgnoreCase(eventId.toString())) {
            throw new InvalidEventException("EVENT_ID_HEADER_MISMATCH", eventId);
        }
        String eventType = requireString(root, "eventType", 150, eventId);
        if (CompanyInvitationClosedEvent.EVENT_TYPE.equals(eventType)) {
            return validateClosed(root, eventId, eventType);
        }
        if (!CompanyInvitationCreatedEvent.EVENT_TYPE.equals(eventType)) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_TYPE", eventId);
        }
        int eventVersion = requireInteger(root, "eventVersion", eventId);
        if (eventVersion != CompanyInvitationCreatedEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = requireInstant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = requireString(root, "aggregateType", 100, eventId);
        String aggregateId = requireString(root, "aggregateId", 100, eventId);

        JsonNode data = requireObject(root, "data", "data", eventId);
        UUID invitationId = requireUuid(data, "invitationId", "data.invitationId", eventId);
        long companyId = longValue(data, "companyId", "data.companyId", eventId);
        String companyName = requireString(data, "companyName", "data.companyName", 1000, eventId);
        String recipientEmail = requireString(data, "recipientEmail", "data.recipientEmail", 1000, eventId);
        String role = requireString(data, "role", "data.role", 50, eventId);
        UUID invitedBy = requireUuid(data, "invitedBy", "data.invitedBy", eventId);
        Instant expiresAt = requireInstant(data, "expiresAt", "data.expiresAt", eventId);
        String language = requireLanguage(data, eventId);

        JsonNode token = requireObject(root, "protectedToken", "protectedToken", eventId);
        String algorithm = requireString(token, "algorithm", "protectedToken.algorithm", 50, eventId);
        String keyId = requireString(token, "keyId", "protectedToken.keyId", 200, eventId);
        String nonce = requireString(token, "nonce", "protectedToken.nonce", 64, eventId);
        String ciphertext = requireString(token, "ciphertext", "protectedToken.ciphertext", 2048, eventId);

        var fields = new ArrayList<>(List.of(
            eventId.toString(), eventType, Integer.toString(eventVersion), toIsoText(occurredAt), aggregateType,
            aggregateId,
            invitationId.toString(), Long.toString(companyId), companyName, recipientEmail, role, invitedBy.toString(),
            toIsoText(expiresAt), algorithm, keyId, nonce, ciphertext));
        // Only if it arrives: earlier events keep their fingerprint.
        if (language != null) {
            fields.add(language);
        }
        String fingerprint = EventFingerprint.of(FINGERPRINT_LABEL, fields);
        var identified = new InvalidEventException.Identified(eventId, eventType, eventVersion, occurredAt,
            SOURCE_SERVICE, aggregateType, aggregateId, fingerprint);

        if (!CompanyInvitationCreatedEvent.AGGREGATE_TYPE.equals(aggregateType)) {
            throw new InvalidEventException("INVALID_AGGREGATE_TYPE", identified);
        }
        if (!aggregateId.equalsIgnoreCase(invitationId.toString())) {
            throw new InvalidEventException("AGGREGATE_ID_MISMATCH", identified);
        }
        if (companyId <= 0) {
            throw new InvalidEventException("INVALID_COMPANY_ID", identified);
        }
        if (companyName.isBlank() || companyName.length() > COMPANY_NAME_MAX || CONTROL.matcher(companyName).find()) {
            throw new InvalidEventException("INVALID_COMPANY_NAME", identified);
        }
        try {
            RecipientPolicy.normalize(NotificationChannel.EMAIL, recipientEmail);
        } catch (IllegalArgumentException exception) {
            throw new InvalidEventException("INVALID_RECIPIENT", identified);
        }
        if (!CompanyInvitationCreatedEvent.INVITABLE_ROLES.contains(role)) {
            throw new InvalidEventException("ROLE_NOT_INVITABLE", identified);
        }
        if (!expiresAt.isAfter(occurredAt)) {
            throw new InvalidEventException("INVALID_EXPIRATION", identified);
        }
        if (!InvitationTokenCipher.ALGORITHM.equals(algorithm)) {
            throw new InvalidEventException("UNSUPPORTED_ALGORITHM", identified);
        }
        if (!KEY_ID.matcher(keyId).matches()) {
            throw new InvalidEventException("INVALID_KEY_ID", identified);
        }
        if (!canonicalBase64(nonce, InvitationTokenCipher.NONCE_BYTES, InvitationTokenCipher.NONCE_BYTES)) {
            throw new InvalidEventException("INVALID_NONCE", identified);
        }
        if (!canonicalBase64(ciphertext, TAG_BYTES + 1, TAG_BYTES + MAX_TOKEN_BYTES)) {
            throw new InvalidEventException("INVALID_CIPHERTEXT", identified);
        }

        var event = new CompanyInvitationCreatedEvent(eventId, eventType, eventVersion, occurredAt, aggregateType,
            aggregateId,
            new CompanyInvitationCreatedEvent.Data(invitationId, companyId, companyName, recipientEmail, role,
                invitedBy, expiresAt, language),
            new EncryptedInvitationToken(algorithm, keyId, nonce, ciphertext));
        return new ValidatedEvent(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE, aggregateType,
            aggregateId, fingerprint, event);
    }

    /**
     * {@code company.invitation.closed} v1: identifiers and reason, without personal data. Its own fingerprint
     * ({@link #CLOSED_FINGERPRINT_LABEL}).
     */
    private ValidatedEvent validateClosed(JsonNode root, UUID eventId, String eventType) {
        int eventVersion = requireInteger(root, "eventVersion", eventId);
        if (eventVersion != CompanyInvitationClosedEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = requireInstant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = requireString(root, "aggregateType", 100, eventId);
        String aggregateId = requireString(root, "aggregateId", 100, eventId);
        JsonNode data = requireObject(root, "data", "data", eventId);
        UUID invitationId = requireUuid(data, "invitationId", "data.invitationId", eventId);
        long companyId = longValue(data, "companyId", "data.companyId", eventId);
        String reasonText = requireString(data, "reason", "data.reason", 50, eventId);

        String fingerprint = EventFingerprint.of(CLOSED_FINGERPRINT_LABEL, List.of(
            eventId.toString(), eventType, Integer.toString(eventVersion), toIsoText(occurredAt), aggregateType,
            aggregateId,
            invitationId.toString(), Long.toString(companyId), reasonText));
        var identified = new InvalidEventException.Identified(eventId, eventType, eventVersion, occurredAt,
            SOURCE_SERVICE, aggregateType, aggregateId, fingerprint);

        if (!CompanyInvitationCreatedEvent.AGGREGATE_TYPE.equals(aggregateType)) {
            throw new InvalidEventException("INVALID_AGGREGATE_TYPE", identified);
        }
        if (!aggregateId.equalsIgnoreCase(invitationId.toString())) {
            throw new InvalidEventException("AGGREGATE_ID_MISMATCH", identified);
        }
        if (companyId <= 0) {
            throw new InvalidEventException("INVALID_COMPANY_ID", identified);
        }
        CompanyInvitationClosedEvent.Reason reason;
        try {
            reason = CompanyInvitationClosedEvent.Reason.valueOf(reasonText);
        } catch (IllegalArgumentException exception) {
            throw new InvalidEventException("INVALID_CLOSE_REASON", identified);
        }
        var event = new CompanyInvitationClosedEvent(eventId, eventType, eventVersion, occurredAt, aggregateType,
            aggregateId, new CompanyInvitationClosedEvent.Data(invitationId, companyId, reason));
        return new ValidatedEvent(eventId, eventType, eventVersion, occurredAt, SOURCE_SERVICE, aggregateType,
            aggregateId, fingerprint, event);
    }

    JsonNode parse(String value) {
        if (value == null || value.isEmpty()) {
            throw new InvalidEventException("MESSAGE_EMPTY", (UUID) null);
        }
        // Quick bound before counting bytes: a UTF-16 character takes up at most 3 UTF-8 bytes.
        if (value.length() > maxMessageBytes || value.getBytes(StandardCharsets.UTF_8).length > maxMessageBytes) {
            throw new InvalidEventException("MESSAGE_TOO_LARGE", (UUID) null);
        }
        JsonNode root;
        try {
            root = mapper.readTree(value);
        } catch (StreamConstraintsException exception) {
            throw new InvalidEventException("MESSAGE_LIMITS_EXCEEDED", (UUID) null);
        } catch (JacksonException exception) {
            // Without Jackson's message: it may quote fragments of the payload.
            throw new InvalidEventException("MALFORMED_JSON", (UUID) null);
        }
        if (root == null || !root.isObject()) {
            throw new InvalidEventException("NOT_A_JSON_OBJECT", (UUID) null);
        }
        return root;
    }

    static UUID eventId(JsonNode root) {
        JsonNode node = root.get("eventId");
        if (node == null || node.isNull()) {
            throw new InvalidEventException("MISSING_FIELD:eventId", (UUID) null);
        }
        if (!node.isString() || !UUID_TEXT.matcher(node.stringValue()).matches()) {
            throw new InvalidEventException("INVALID_EVENT_ID", (UUID) null);
        }
        return UUID.fromString(node.stringValue());
    }

    static JsonNode requireField(JsonNode parent, String name, String path, UUID eventId) {
        JsonNode node = parent.get(name);
        if (node == null || node.isNull()) {
            throw new InvalidEventException("MISSING_FIELD:" + path, eventId);
        }
        return node;
    }

    static String requireString(JsonNode parent, String name, int max, UUID eventId) {
        return requireString(parent, name, name, max, eventId);
    }

    static String requireString(JsonNode parent, String name, String path, int max, UUID eventId) {
        JsonNode node = requireField(parent, name, path, eventId);
        if (!node.isString() || node.stringValue().length() > max) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return node.stringValue();
    }

    static JsonNode requireObject(JsonNode parent, String name, String path, UUID eventId) {
        JsonNode node = requireField(parent, name, path, eventId);
        if (!node.isObject()) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return node;
    }

    /** {@code data.language}, optional ({@code null} in the events from before that field). */
    static String requireLanguage(JsonNode data, UUID eventId) {
        JsonNode node = data.get("language");
        if (node == null || node.isNull()) {
            return null;
        }
        String language = requireString(data, "language", "data.language", 5, eventId);
        if (!LANGUAGE.matcher(language).matches()) {
            throw new InvalidEventException("INVALID_FIELD:data.language", eventId);
        }
        return language;
    }

    static UUID requireUuid(JsonNode parent, String name, String path, UUID eventId) {
        String text = requireString(parent, name, path, 36, eventId);
        if (!UUID_TEXT.matcher(text).matches()) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return UUID.fromString(text);
    }

    static int requireInteger(JsonNode parent, String name, UUID eventId) {
        JsonNode node = requireField(parent, name, name, eventId);
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new InvalidEventException("INVALID_FIELD:" + name, eventId);
        }
        return node.intValue();
    }

    static long longValue(JsonNode parent, String name, String path, UUID eventId) {
        JsonNode node = requireField(parent, name, path, eventId);
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return node.longValue();
    }

    static Instant requireInstant(JsonNode parent, String name, String path, UUID eventId) {
        String text = requireString(parent, name, path, 40, eventId);
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException exception) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
    }

    /** Standard Base64 with padding, in canonical form, that decodes to {@code [min, max]} bytes. */
    private static boolean canonicalBase64(String text, int minBytes, int maxBytes) {
        try {
            byte[] bytes = Base64.getDecoder().decode(text);
            return bytes.length >= minBytes && bytes.length <= maxBytes
                && Base64.getEncoder().encodeToString(bytes).equals(text);
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    static String toIsoText(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }
}
