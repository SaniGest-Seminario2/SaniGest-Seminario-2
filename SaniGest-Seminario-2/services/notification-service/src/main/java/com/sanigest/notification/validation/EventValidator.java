package com.sanigest.notification.validation;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.notification.config.NotificationKafkaProperties;
import com.sanigest.notification.enums.NotificationChannel;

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
import com.sanigest.notification.dtos.ValidatedEvent;
import com.sanigest.notification.exceptions.InvalidEventException;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.security.EventFingerprint;

/**
 * Interpreta y valida {@code company.invitation.created} v1 tal como lo publica Company Service (contrato
 * {@link CompanyInvitationCreatedEvent}, con {@code protectedToken} en la raíz) y {@code company.invitation.closed} v1
 * ({@link CompanyInvitationClosedEvent}), que comparten topic y clave de partición.
 * <p>
 * <b>Deserialización segura:</b> se lee un árbol JSON y cada campo se extrae explícitamente con su tipo; nunca se
 * instancian clases indicadas por el mensaje (sin tipado polimórfico). Límites: tamaño del mensaje, profundidad,
 * longitud de textos y números; las claves duplicadas y el contenido tras el objeto se rechazan. Los campos
 * desconocidos se ignoran (evolución aditiva del contrato v1) y no forman parte del fingerprint.
 * <p>
 * Fases:
 * <ol>
 *   <li>Sobre y tipos: tamaño, JSON, {@code eventId}, cabecera {@code event-id}, tipo/versión soportados y todos
 *       los campos con su tipo. Un fallo aquí no es identificable: solo cuarentena.</li>
 *   <li>Fingerprint ({@link EventFingerprint}, canonicalización v1 documentada en {@link #FINGERPRINT_LABEL}).</li>
 *   <li>Reglas semánticas: un fallo es identificable y queda como Inbox REJECTED.</li>
 * </ol>
 * La estructura del token se valida (Base64 canónico, longitudes) pero no se descifra: eso no prueba su
 * autenticidad, que dependerá del tag AES-GCM al descifrar.
 */
@Component
public class EventValidator implements IncomingEventValidator {

    /** Servicio de origen del contrato (no se toma del mensaje). */
    public static final String SOURCE_SERVICE = "company-service";

    /**
     * Etiqueta de la canonicalización v1 del fingerprint. Campos, en orden: eventId, eventType, eventVersion,
     * occurredAt, aggregateType, aggregateId, data.invitationId, data.companyId, data.companyName,
     * data.recipientEmail, data.role, data.invitedBy, data.expiresAt, protectedToken.algorithm,
     * protectedToken.keyId, protectedToken.nonce, protectedToken.ciphertext y, solo si llega, data.language.
     */
    public static final String FINGERPRINT_LABEL = "sanigest:inbox:company.invitation.created.v1:fingerprint:v1";

    /**
     * Canonicalización v1 del fingerprint de {@code company.invitation.closed} v1. Campos, en orden: eventId,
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
    /** Forma de una etiqueta de idioma. Una sin plantillas propias se envía en el idioma predeterminado. */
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
            throw new IllegalArgumentException("maxMessageBytes debe ser al menos 1024");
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
     * @param value         valor del registro Kafka
     * @param eventIdHeader cabecera {@code event-id}, si existe; debe coincidir con {@code eventId}
     * @throws InvalidEventException si el mensaje no cumple el contrato (error permanente)
     */
    @Override
    public ValidatedEvent validate(String value, String eventIdHeader) {
        JsonNode root = parse(value);

        UUID eventId = eventId(root);
        if (eventIdHeader != null && !eventIdHeader.strip().equalsIgnoreCase(eventId.toString())) {
            throw new InvalidEventException("EVENT_ID_HEADER_MISMATCH", eventId);
        }
        String eventType = string(root, "eventType", 150, eventId);
        if (CompanyInvitationClosedEvent.EVENT_TYPE.equals(eventType)) {
            return validateClosed(root, eventId, eventType);
        }
        if (!CompanyInvitationCreatedEvent.EVENT_TYPE.equals(eventType)) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_TYPE", eventId);
        }
        int eventVersion = integer(root, "eventVersion", eventId);
        if (eventVersion != CompanyInvitationCreatedEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = instant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = string(root, "aggregateType", 100, eventId);
        String aggregateId = string(root, "aggregateId", 100, eventId);

        JsonNode data = object(root, "data", "data", eventId);
        UUID invitationId = uuid(data, "invitationId", "data.invitationId", eventId);
        long companyId = longValue(data, "companyId", "data.companyId", eventId);
        String companyName = string(data, "companyName", "data.companyName", 1000, eventId);
        String recipientEmail = string(data, "recipientEmail", "data.recipientEmail", 1000, eventId);
        String role = string(data, "role", "data.role", 50, eventId);
        UUID invitedBy = uuid(data, "invitedBy", "data.invitedBy", eventId);
        Instant expiresAt = instant(data, "expiresAt", "data.expiresAt", eventId);
        String language = language(data, eventId);

        JsonNode token = object(root, "protectedToken", "protectedToken", eventId);
        String algorithm = string(token, "algorithm", "protectedToken.algorithm", 50, eventId);
        String keyId = string(token, "keyId", "protectedToken.keyId", 200, eventId);
        String nonce = string(token, "nonce", "protectedToken.nonce", 64, eventId);
        String ciphertext = string(token, "ciphertext", "protectedToken.ciphertext", 2048, eventId);

        var fields = new ArrayList<>(List.of(
            eventId.toString(), eventType, Integer.toString(eventVersion), iso(occurredAt), aggregateType, aggregateId,
            invitationId.toString(), Long.toString(companyId), companyName, recipientEmail, role, invitedBy.toString(),
            iso(expiresAt), algorithm, keyId, nonce, ciphertext));
        // Solo si llega: los eventos anteriores conservan su huella.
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
        } catch (IllegalArgumentException e) {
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
     * {@code company.invitation.closed} v1: identificadores y motivo, sin datos personales. Fingerprint propio
     * ({@link #CLOSED_FINGERPRINT_LABEL}).
     */
    private ValidatedEvent validateClosed(JsonNode root, UUID eventId, String eventType) {
        int eventVersion = integer(root, "eventVersion", eventId);
        if (eventVersion != CompanyInvitationClosedEvent.EVENT_VERSION) {
            throw new InvalidEventException("UNSUPPORTED_EVENT_VERSION", eventId);
        }
        Instant occurredAt = instant(root, "occurredAt", "occurredAt", eventId);
        String aggregateType = string(root, "aggregateType", 100, eventId);
        String aggregateId = string(root, "aggregateId", 100, eventId);
        JsonNode data = object(root, "data", "data", eventId);
        UUID invitationId = uuid(data, "invitationId", "data.invitationId", eventId);
        long companyId = longValue(data, "companyId", "data.companyId", eventId);
        String reasonText = string(data, "reason", "data.reason", 50, eventId);

        String fingerprint = EventFingerprint.of(CLOSED_FINGERPRINT_LABEL, List.of(
            eventId.toString(), eventType, Integer.toString(eventVersion), iso(occurredAt), aggregateType, aggregateId,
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
        } catch (IllegalArgumentException e) {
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
        // Cota rápida antes de contar bytes: un carácter UTF-16 ocupa como máximo 3 bytes UTF-8.
        if (value.length() > maxMessageBytes || value.getBytes(StandardCharsets.UTF_8).length > maxMessageBytes) {
            throw new InvalidEventException("MESSAGE_TOO_LARGE", (UUID) null);
        }
        JsonNode root;
        try {
            root = mapper.readTree(value);
        } catch (StreamConstraintsException e) {
            throw new InvalidEventException("MESSAGE_LIMITS_EXCEEDED", (UUID) null);
        } catch (JacksonException e) {
            // Sin el mensaje de Jackson: puede citar fragmentos del payload.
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

    static JsonNode field(JsonNode parent, String name, String path, UUID eventId) {
        JsonNode node = parent.get(name);
        if (node == null || node.isNull()) {
            throw new InvalidEventException("MISSING_FIELD:" + path, eventId);
        }
        return node;
    }

    static String string(JsonNode parent, String name, int max, UUID eventId) {
        return string(parent, name, name, max, eventId);
    }

    static String string(JsonNode parent, String name, String path, int max, UUID eventId) {
        JsonNode node = field(parent, name, path, eventId);
        if (!node.isString() || node.stringValue().length() > max) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return node.stringValue();
    }

    static JsonNode object(JsonNode parent, String name, String path, UUID eventId) {
        JsonNode node = field(parent, name, path, eventId);
        if (!node.isObject()) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return node;
    }

    /** {@code data.language}, opcional ({@code null} en los eventos anteriores a ese campo). */
    static String language(JsonNode data, UUID eventId) {
        JsonNode node = data.get("language");
        if (node == null || node.isNull()) {
            return null;
        }
        String language = string(data, "language", "data.language", 5, eventId);
        if (!LANGUAGE.matcher(language).matches()) {
            throw new InvalidEventException("INVALID_FIELD:data.language", eventId);
        }
        return language;
    }

    static UUID uuid(JsonNode parent, String name, String path, UUID eventId) {
        String text = string(parent, name, path, 36, eventId);
        if (!UUID_TEXT.matcher(text).matches()) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return UUID.fromString(text);
    }

    static int integer(JsonNode parent, String name, UUID eventId) {
        JsonNode node = field(parent, name, name, eventId);
        if (!node.isIntegralNumber() || !node.canConvertToInt()) {
            throw new InvalidEventException("INVALID_FIELD:" + name, eventId);
        }
        return node.intValue();
    }

    static long longValue(JsonNode parent, String name, String path, UUID eventId) {
        JsonNode node = field(parent, name, path, eventId);
        if (!node.isIntegralNumber() || !node.canConvertToLong()) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
        return node.longValue();
    }

    static Instant instant(JsonNode parent, String name, String path, UUID eventId) {
        String text = string(parent, name, path, 40, eventId);
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            throw new InvalidEventException("INVALID_FIELD:" + path, eventId);
        }
    }

    /** Base64 estándar con relleno, en forma canónica, que decodifica a {@code [min, max]} bytes. */
    private static boolean canonicalBase64(String text, int minBytes, int maxBytes) {
        try {
            byte[] bytes = Base64.getDecoder().decode(text);
            return bytes.length >= minBytes && bytes.length <= maxBytes
                && Base64.getEncoder().encodeToString(bytes).equals(text);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    static String iso(Instant instant) {
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }
}
