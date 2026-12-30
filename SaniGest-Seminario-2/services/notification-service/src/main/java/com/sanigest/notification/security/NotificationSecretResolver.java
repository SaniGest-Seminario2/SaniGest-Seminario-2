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
 * Recovers, for internal use by the future delivery process, the token of the invitation associated with a
 * notification.
 * There is no endpoint or generic API: it only decrypts the material stored by the service itself for an eligible
 * COMPANY_INVITATION notification, never a payload provided by a client.
 * <p>
 * <b>Flow</b>:
 * <ol>
 *   <li>Short, <b>read-only</b> transaction: it loads {@link Notification} and {@link NotificationPayload} and
 *       copies them into an immutable {@link Snapshot}. No entity or Hibernate proxy leaves the transaction and
 *       nothing is modified.</li>
 *   <li>Outside the transaction: eligibility (type, channel, status, validity with {@link Clock}), strict reading of
 *       {@code protected_data}, consistency between the notification, the payload and its template data.</li>
 *   <li>Decryption with {@link InvitationTokenDecryptionService}. Key resolution (local today; KMS or Vault in
 *       the future) happens without an open transaction.</li>
 * </ol>
 * <b>Statuses that allow access to the secret</b>: {@code PENDING} (without a {@code claimId}) and
 * {@code PROCESSING} with the same {@code claimId} the caller presents (the future worker's lease). SENT, CANCELLED,
 * EXPIRED and FAILED do not allow decrypting in the normal flow; recovering FAILED will require a future authorized
 * policy. Knowing the {@code notificationId} is not enough: each access validates status, validity and consistency
 * again.
 * <p>
 * The local validity does not prove that Company Service has not revoked the invitation after issuing the event: the
 * future acceptance must always validate the real status of {@code CompanyInvitation}.
 * <p>
 * It does not query Company DB or other services, send emails, publish events or change statuses. The logs only
 * carry notificationId, eventId, invitationId and the reason.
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
     * @param notificationId COMPANY_INVITATION notification
     * @param claimId        {@code null} for a PENDING notification; the lease's {@code claimId} for PROCESSING
     * @return the decrypted token; the caller must close it as soon as it no longer needs it
     * @throws InvitationDecryptionException if it is not eligible, is inconsistent or cannot be decrypted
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

    // ---------- loading (within the read-only transaction) ----------

    private Snapshot load(UUID notificationId) {
        Notification n = notifications.findById(notificationId)
            .orElseThrow(() -> new InvitationDecryptionException(DecryptionFailure.NOTIFICATION_NOT_FOUND));
        NotificationPayload p = payloads.findById(notificationId).orElse(null);
        return new Snapshot(n.getId(), n.getSourceEventId(), n.getSourceService(), n.getCompanyId(), n.getReferenceId(),
            n.getType(), n.getChannel(), n.getRecipient(), n.getStatus(), n.getClaimId(), n.getExpiresAt(),
            p == null ? null : p.getNotificationId(), p == null ? null : p.getPayloadVersion(),
            p == null ? null : p.getTemplateData(), p == null ? null : p.getProtectedData());
    }

    // ---------- validation (without a transaction) ----------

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

        // The notification's metadata and the authenticated ones must describe the same invitation.
        boolean consistent = c.eventId().equals(s.sourceEventId())
            && c.invitationId().toString().equals(s.referenceId())
            && Objects.equals(s.companyId(), c.companyId())
            && recipientMatches(s.recipient(), c.recipientEmail())
            && c.expiresAt().truncatedTo(ChronoUnit.MICROS).equals(s.expiresAt());
        if (!consistent) {
            throw failure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT);
        }
        // The future template is rendered with template_data: it must speak of the same invitation as the token.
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
        // It expires exactly at expiresAt: now >= expiresAt.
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
     * Reads {@code protected_data} with the {@value CompanyInvitationEventHandler#PROTECTED_FORMAT} format. Each
     * value must be in the exact representation it was written with (canonical UUID, ISO-8601 instant of
     * {@link DateTimeFormatter#ISO_INSTANT}): that way the AAD is rebuilt with the same bytes Company Service used.
     * Something is missing or has another form → INCOMPATIBLE_PROTECTED_PAYLOAD; it is never completed or corrected.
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

    // ---------- strict JSON reading ----------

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
            // Without Jackson's message: it may quote fragments of the content.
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
            // falls through to the common failure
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
            // falls through to the common failure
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

    // ---------- immutable internal models ----------

    /** Copy of the data read, without entities. {@code toString()} without the recipient or protected material. */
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

    /** Encrypted material and rebuilt AAD context. The {@code toString()} of both already hides what is sensitive. */
    record ProtectedInvitation(EncryptedInvitationToken token, InvitationEncryptionContext context) {}
}
