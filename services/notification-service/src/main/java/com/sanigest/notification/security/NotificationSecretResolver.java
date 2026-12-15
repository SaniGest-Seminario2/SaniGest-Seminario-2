package com.sanigest.notification.security;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.enums.NotificationType;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.handlers.CompanyInvitationEventHandler;
import com.sanigest.notification.policy.RecipientPolicy;
import com.sanigest.notification.validation.EventValidator;

/**
 * Recupera, para uso interno del futuro proceso de entrega, el token de la invitación asociada a una notificación.
 * No hay endpoint ni API genérica: solo descifra el material guardado por el propio servicio para una notificación
 * COMPANY_INVITATION elegible, nunca un payload aportado por un cliente.
 * <p>
 * <b>Flujo</b>:
 * <ol>
 *   <li>Transacción de <b>solo lectura</b> y corta: carga {@link Notification} y {@link NotificationPayload} y los
 *       copia en un {@link Snapshot} inmutable. Ninguna entidad ni proxy de Hibernate sale de la transacción y no
 *       se modifica nada.</li>
 *   <li>Fuera de la transacción: elegibilidad (tipo, canal, estado, vigencia con {@link Clock}), lectura estricta de
 *       {@code protected_data}, consistencia entre la notificación, el payload y sus datos de plantilla.</li>
 *   <li>Descifrado con {@link InvitationTokenDecryptionService}. La resolución de claves (local hoy; KMS o Vault en
 *       el futuro) ocurre sin transacción abierta.</li>
 * </ol>
 * <b>Estados que permiten acceder al secreto</b>: {@code PENDING} (sin {@code claimId}) y {@code PROCESSING} con el
 * mismo {@code claimId} que presenta el llamador (el lease del futuro worker). SENT, CANCELLED, EXPIRED y FAILED no
 * permiten descifrar en el flujo normal; recuperar FAILED exigirá una política autorizada futura. Conocer el
 * {@code notificationId} no basta: cada acceso vuelve a validar estado, vigencia y consistencia.
 * <p>
 * La vigencia local no prueba que Company Service no haya revocado la invitación después de emitir el evento: la
 * aceptación futura siempre debe validar el estado real de {@code CompanyInvitation}.
 * <p>
 * No consulta Company DB ni otros servicios, no envía correos, no publica eventos y no cambia estados. Los logs solo
 * llevan notificationId, eventId, invitationId y el motivo.
 */
@Component
public class NotificationSecretResolver {

    private static final Logger log = LoggerFactory.getLogger(NotificationSecretResolver.class);

    static final String AAD_VERSION = "v1";

    private static final JsonMapper JSON = JsonMapper.builder()
        .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .build();

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final TransactionOperations readOnly;
    private final InvitationTokenDecryptionService decryption;
    private final Clock clock;

    @Autowired
    public NotificationSecretResolver(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                      PlatformTransactionManager transactionManager,
                                      InvitationTokenDecryptionService decryption, Clock clock) {
        this(notifications, payloads, readOnlyTemplate(transactionManager), decryption, clock);
    }

    NotificationSecretResolver(NotificationRepository notifications, NotificationPayloadRepository payloads,
                               TransactionOperations readOnly, InvitationTokenDecryptionService decryption, Clock clock) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.payloads = Objects.requireNonNull(payloads, "payloads");
        this.readOnly = Objects.requireNonNull(readOnly, "readOnly");
        this.decryption = Objects.requireNonNull(decryption, "decryption");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * @param notificationId notificación COMPANY_INVITATION
     * @param claimId        {@code null} para una notificación PENDING; el {@code claimId} del lease para PROCESSING
     * @return el token descifrado; el llamador debe cerrarlo en cuanto deje de necesitarlo
     * @throws InvitationDecryptionException si no es elegible, es inconsistente o no se puede descifrar
     */
    public DecryptedInvitationToken resolveInvitationToken(UUID notificationId, UUID claimId) {
        Objects.requireNonNull(notificationId, "notificationId");
        Snapshot snapshot = null;
        try {
            snapshot = readOnly.execute(status -> load(notificationId));
            ProtectedInvitation material = verify(Objects.requireNonNull(snapshot), claimId, clock.instant());
            DecryptedInvitationToken token = decryption.decrypt(material.token(), material.context());
            log.debug("Token de invitación recuperado: notificationId={}, eventId={}, invitationId={}",
                notificationId, snapshot.sourceEventId(), snapshot.referenceId());
            return token;
        } catch (InvitationDecryptionException e) {
            log.warn("Token de invitación no recuperado: notificationId={}, eventId={}, invitationId={}, reason={}, retryable={}",
                notificationId, snapshot == null ? null : snapshot.sourceEventId(),
                snapshot == null ? null : snapshot.referenceId(), e.failure(), e.retryable());
            throw e;
        }
    }

    // ---------- carga (dentro de la transacción de solo lectura) ----------

    private Snapshot load(UUID notificationId) {
        Notification n = notifications.findById(notificationId)
            .orElseThrow(() -> new InvitationDecryptionException(DecryptionFailure.NOTIFICATION_NOT_FOUND));
        NotificationPayload p = payloads.findById(notificationId).orElse(null);
        return new Snapshot(n.getId(), n.getSourceEventId(), n.getSourceService(), n.getCompanyId(), n.getReferenceId(),
            n.getType(), n.getChannel(), n.getRecipient(), n.getStatus(), n.getClaimId(), n.getExpiresAt(),
            p == null ? null : p.getNotificationId(), p == null ? null : p.getPayloadVersion(),
            p == null ? null : p.getTemplateData(), p == null ? null : p.getProtectedData());
    }

    // ---------- validación (sin transacción) ----------

    static ProtectedInvitation verify(Snapshot s, UUID claimId, Instant now) {
        requireEligible(s, claimId, now);

        if (s.payloadNotificationId() == null || s.protectedData() == null) {
            throw failure(DecryptionFailure.PROTECTED_DATA_MISSING);
        }
        if (!s.payloadNotificationId().equals(s.notificationId())) {
            throw failure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT);
        }
        if (!Objects.equals(s.payloadVersion(), NotificationPayload.CURRENT_VERSION)) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }

        ProtectedInvitation material = parseProtectedData(s.protectedData());
        InvitationEncryptionContext c = material.context();

        // Los metadatos de la notificación y los autenticados deben describir la misma invitación.
        boolean consistent = c.eventId().equals(s.sourceEventId())
            && c.invitationId().toString().equals(s.referenceId())
            && Objects.equals(s.companyId(), c.companyId())
            && recipientMatches(s.recipient(), c.recipientEmail())
            && c.expiresAt().truncatedTo(ChronoUnit.MICROS).equals(s.expiresAt());
        if (!consistent) {
            throw failure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT);
        }
        // La plantilla futura se renderiza con template_data: debe hablar de la misma invitación que el token.
        requireTemplateConsistent(s.templateData(), c);
        return material;
    }

    private static void requireEligible(Snapshot s, UUID claimId, Instant now) {
        if (s.type() != NotificationType.COMPANY_INVITATION || s.channel() != NotificationChannel.EMAIL) {
            throw failure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
        boolean stateAllows = switch (s.status()) {
            case PENDING -> claimId == null;
            case PROCESSING -> claimId != null && claimId.equals(s.claimId());
            case SENT, FAILED, CANCELLED, EXPIRED, DELIVERY_UNKNOWN -> false;
        };
        if (!stateAllows) {
            throw failure(DecryptionFailure.NOTIFICATION_NOT_ELIGIBLE);
        }
        if (!EventValidator.SOURCE_SERVICE.equals(s.sourceService()) || s.expiresAt() == null) {
            throw failure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT);
        }
        // Vence exactamente en expiresAt: now >= expiresAt.
        if (!now.isBefore(s.expiresAt())) {
            throw failure(DecryptionFailure.INVITATION_EXPIRED);
        }
    }

    private static boolean recipientMatches(String notificationRecipient, String authenticatedRecipient) {
        try {
            return RecipientPolicy.normalize(NotificationChannel.EMAIL, authenticatedRecipient).equals(notificationRecipient);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    /**
     * Lee {@code protected_data} con el formato {@value CompanyInvitationEventHandler#PROTECTED_FORMAT}. Cada valor
     * debe estar en la representación exacta con la que se escribió (UUID canónico, instante ISO-8601 de
     * {@link DateTimeFormatter#ISO_INSTANT}): así el AAD se reconstruye con los mismos bytes que usó Company Service.
     * Falta algo o tiene otra forma → INCOMPATIBLE_PROTECTED_PAYLOAD; nunca se completa ni se corrige.
     */
    static ProtectedInvitation parseProtectedData(String json) {
        JsonNode root = readObject(json);
        if (!CompanyInvitationEventHandler.PROTECTED_FORMAT.equals(text(root, "format"))) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        JsonNode t = object(root, "token");
        var token = new EncryptedInvitationToken(text(t, "algorithm"), text(t, "keyId"), text(t, "nonce"), text(t, "ciphertext"));

        JsonNode aad = object(root, "aad");
        if (!AAD_VERSION.equals(text(aad, "version"))) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        String eventType = text(aad, "eventType");
        int eventVersion = (int) integral(aad, "eventVersion", Integer.MIN_VALUE, Integer.MAX_VALUE);
        if (!CompanyInvitationCreatedEvent.EVENT_TYPE.equals(eventType)
            || eventVersion != CompanyInvitationCreatedEvent.EVENT_VERSION) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        var context = new InvitationEncryptionContext(uuid(aad, "eventId"), uuid(aad, "invitationId"),
            integral(aad, "companyId", Long.MIN_VALUE, Long.MAX_VALUE), text(aad, "recipientEmail"), eventType,
            eventVersion, text(aad, "role"), instant(aad, "expiresAt"));
        return new ProtectedInvitation(token, context);
    }

    private static void requireTemplateConsistent(String templateData, InvitationEncryptionContext c) {
        JsonNode t;
        try {
            t = readObject(templateData);
        } catch (InvitationDecryptionException e) {
            throw failure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT);
        }
        boolean consistent = c.invitationId().toString().equals(optionalText(t, "invitationId"))
            && t.path("companyId").isIntegralNumber() && t.path("companyId").canConvertToLong()
            && t.path("companyId").longValue() == c.companyId()
            && c.recipientEmail().equals(optionalText(t, "recipientEmail"))
            && c.role().equals(optionalText(t, "role"))
            && DateTimeFormatter.ISO_INSTANT.format(c.expiresAt()).equals(optionalText(t, "expiresAt"));
        if (!consistent) {
            throw failure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT);
        }
    }

    // ---------- lectura JSON estricta ----------

    private static JsonNode readObject(String json) {
        if (json == null) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        try {
            JsonNode node = JSON.readTree(json);
            if (node == null || !node.isObject()) {
                throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
            }
            return node;
        } catch (JacksonException e) {
            // Sin el mensaje de Jackson: puede citar fragmentos del contenido.
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
    }

    private static JsonNode object(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isObject()) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        return node;
    }

    private static String text(JsonNode parent, String name) {
        String value = optionalText(parent, name);
        if (value == null || value.isEmpty()) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        return value;
    }

    private static String optionalText(JsonNode parent, String name) {
        JsonNode node = parent.get(name);
        return node != null && node.isString() ? node.stringValue() : null;
    }

    private static long integral(JsonNode parent, String name, long min, long max) {
        JsonNode node = parent.get(name);
        if (node == null || !node.isIntegralNumber() || !node.canConvertToLong()
            || node.longValue() < min || node.longValue() > max) {
            throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
        }
        return node.longValue();
    }

    private static UUID uuid(JsonNode parent, String name) {
        String text = text(parent, name);
        try {
            UUID value = UUID.fromString(text);
            if (value.toString().equals(text)) {
                return value;
            }
        } catch (IllegalArgumentException e) {
            // cae al fallo común
        }
        throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
    }

    private static Instant instant(JsonNode parent, String name) {
        String text = text(parent, name);
        try {
            Instant value = Instant.parse(text);
            if (DateTimeFormatter.ISO_INSTANT.format(value).equals(text)) {
                return value;
            }
        } catch (DateTimeParseException e) {
            // cae al fallo común
        }
        throw failure(DecryptionFailure.INCOMPATIBLE_PROTECTED_PAYLOAD);
    }

    private static InvitationDecryptionException failure(DecryptionFailure failure) {
        return new InvitationDecryptionException(failure);
    }

    private static TransactionOperations readOnlyTemplate(PlatformTransactionManager transactionManager) {
        var template = new TransactionTemplate(transactionManager);
        template.setReadOnly(true);
        template.setTimeout(5);
        return template;
    }

    // ---------- modelos internos inmutables ----------

    /** Copia de los datos leídos, sin entidades. {@code toString()} sin destinatario ni material protegido. */
    record Snapshot(UUID notificationId, UUID sourceEventId, String sourceService, Long companyId, String referenceId,
                    NotificationType type, NotificationChannel channel, String recipient, NotificationStatus status,
                    UUID claimId, Instant expiresAt, UUID payloadNotificationId, Integer payloadVersion,
                    String templateData, String protectedData) {
        @Override
        public String toString() {
            return "Snapshot[notificationId=" + notificationId + ", sourceEventId=" + sourceEventId + ", type=" + type
                + ", channel=" + channel + ", status=" + status + "]";
        }
    }

    /** Material cifrado y contexto AAD reconstruido. Los {@code toString()} de ambos ya ocultan lo sensible. */
    record ProtectedInvitation(EncryptedInvitationToken token, InvitationEncryptionContext context) {}
}
