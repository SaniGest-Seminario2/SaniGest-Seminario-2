package com.sanigest.notification.entity;

import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.policy.RecipientPolicy;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Delivery record of a notification through a channel to a recipient.
 * <ul>
 *   <li>{@code id} identifies the delivery. It is different from {@code sourceEventId} (the {@code eventId} of the
 *   Kafka
 *       event that caused it) and from {@code referenceId} (the business aggregate, e.g. the invitation).</li>
 *   <li>{@code companyId} and {@code referenceId} are logical references to other services: there are no JPA
 *       relations or foreign keys between databases.</li>
 *   <li>Uniqueness of the delivery: {@code (source_event_id, type, channel, recipient)}, see
 *       {@code db/migration/V1__baseline.sql}. A duplicate event cannot create a second equivalent delivery.</li>
 *   <li>{@code templateKey}/{@code templateVersion} identify the template; the rendered content is not
 *       stored, nor are tokens, invitation links, keys or credentials.</li>
 *   <li>{@code attempts}, {@code nextAttemptAt}, {@code lockedBy}/{@code lockedUntil}/{@code claimId},
 *       {@code lastErrorCode}, {@code deliveryStartedAt} and {@code smtpMessageId} are managed by the delivery
 *       worker
 *       ({@code NotificationClaimService}, {@code NotificationDeliveryStateService}) with SQL conditional on
 *       {@code claimId} (fencing token); the entity does not expose those transitions so as not to compete with
 *       it.</li>
 *   <li>{@code attempts} counts <b>claims</b> (it is incremented when claiming), not SMTP connections.</li>
 *   <li>{@code deliveryStartedAt} is recorded (and committed) right before calling the SMTP server: it tells a
 *       claim abandoned before sending (recoverable) from one that may have sent (DELIVERY_UNKNOWN).</li>
 * </ul>
 * All dates are {@link Instant} truncated to microseconds (PostgreSQL's precision).
 */
@Entity
@Table(name = "notifications")
public class Notification {

    public static final int SOURCE_SERVICE_MAX = 100;
    public static final int CORRELATION_ID_MAX = 100;
    public static final int REFERENCE_ID_MAX = 100;
    public static final int RECIPIENT_MAX = RecipientPolicy.EMAIL_MAX_LENGTH;
    public static final int TEMPLATE_KEY_MAX = 100;
    public static final int LAST_ERROR_CODE_MAX = 100;
    public static final int LOCKED_BY_MAX = 100;
    public static final int SMTP_MESSAGE_ID_MAX = 255;

    /** Service names in kebab-case: {@code company-service}. */
    private static final Pattern SERVICE_NAME = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    /** Template keys: {@code company-invitation}, {@code invoice.created}. */
    private static final Pattern TEMPLATE_KEY = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");
    /** Technical identifiers: without spaces or control characters. */
    private static final Pattern TECHNICAL_ID = Pattern.compile("[A-Za-z0-9._:-]+");

    @Id
    private UUID id;

    @Column(name = "source_event_id", nullable = false, updatable = false)
    private UUID sourceEventId;

    @Column(name = "source_service", nullable = false, updatable = false, length = SOURCE_SERVICE_MAX)
    private String sourceService;

    @Column(name = "correlation_id", updatable = false, length = CORRELATION_ID_MAX)
    private String correlationId;

    @Column(name = "company_id", updatable = false)
    private Long companyId;

    @Column(name = "reference_id", updatable = false, length = REFERENCE_ID_MAX)
    private String referenceId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 50)
    private NotificationType type;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 20)
    private NotificationChannel channel;

    @Column(nullable = false, updatable = false, length = RECIPIENT_MAX)
    private String recipient;

    @Column(name = "template_key", nullable = false, updatable = false, length = TEMPLATE_KEY_MAX)
    private String templateKey;

    @Column(name = "template_version", nullable = false, updatable = false)
    private Integer templateVersion;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private NotificationStatus status;

    @Column(nullable = false)
    private Integer attempts;

    @Column(name = "next_attempt_at", nullable = false)
    private Instant nextAttemptAt;

    @Column(name = "expires_at", updatable = false)
    private Instant expiresAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "sent_at")
    private Instant sentAt;

    @Column(name = "last_error_code", length = LAST_ERROR_CODE_MAX)
    private String lastErrorCode;

    @Column(name = "locked_by", length = LOCKED_BY_MAX)
    private String lockedBy;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "claim_id")
    private UUID claimId;

    /** Start of the last SMTP operation committed in PostgreSQL; {@code null} if it did not start or was not accepted. */
    @Column(name = "delivery_started_at")
    private Instant deliveryStartedAt;

    /** {@code Message-ID} sent in the accepted email. Without business data; it deduplicates nothing. */
    @Column(name = "smtp_message_id", length = SMTP_MESSAGE_ID_MAX)
    private String smtpMessageId;

    @Version
    @Column(nullable = false)
    private Long version;

    protected Notification() {}

    /**
     * Source data of a new notification. {@code correlationId}, {@code companyId}, {@code referenceId} and
     * {@code expiresAt} may be null unless the {@link NotificationType} requires them.
     */
    public record Draft(
        UUID sourceEventId,
        String sourceService,
        String correlationId,
        Long companyId,
        String referenceId,
        NotificationType type,
        NotificationChannel channel,
        String recipient,
        String templateKey,
        int templateVersion,
        Instant expiresAt
    ) {
        /** Without the recipient: it is personal data. */
        @Override
        public String toString() {
            return "Draft[sourceEventId=" + sourceEventId + ", sourceService=" + sourceService + ", type=" + type
                + ", channel=" + channel + ", templateKey=" + templateKey + ", templateVersion=" + templateVersion
                + "]";
        }
    }

    /**
     * Creates a PENDING notification, eligible from {@code now}, without attempts, without a lease and
     * without an error.
     *
     * @throws IllegalArgumentException if some value is invalid; the message names the field, not its
     * value
     */
    public static Notification create(Draft draft, Instant now) {
        Objects.requireNonNull(draft, "draft");
        Instant at = truncateToMicros(Objects.requireNonNull(now, "now"));
        var notification = new Notification();
        notification.id = UUID.randomUUID();
        notification.type = requireValue(draft.type(), "type");
        notification.channel = requireValue(draft.channel(), "channel");
        notification.sourceEventId = requireValue(draft.sourceEventId(), "sourceEventId");
        notification.sourceService = requireMatching(draft.sourceService(), "sourceService", SOURCE_SERVICE_MAX,
            SERVICE_NAME);
        notification.correlationId = draft.correlationId() == null ? null
            : requireMatching(draft.correlationId(), "correlationId", CORRELATION_ID_MAX, TECHNICAL_ID);
        notification.companyId = companyId(draft.companyId(), notification.type);
        notification.referenceId = referenceId(draft.referenceId(), notification.type);
        notification.recipient = RecipientPolicy.normalize(notification.channel, draft.recipient());
        notification.templateKey = requireMatching(draft.templateKey(), "templateKey", TEMPLATE_KEY_MAX, TEMPLATE_KEY);
        if (draft.templateVersion() <= 0) {
            throw new IllegalArgumentException("templateVersion must be greater than zero");
        }
        notification.templateVersion = draft.templateVersion();
        notification.expiresAt = expiresAt(draft.expiresAt(), notification.type, at);
        notification.status = NotificationStatus.PENDING;
        notification.attempts = 0;
        notification.nextAttemptAt = at;
        notification.createdAt = at;
        notification.updatedAt = at;
        return notification;
    }

    /**
     * Records a notification that had already expired when received ({@code now >= expiresAt}): it starts as
     * {@link NotificationStatus#EXPIRED}, terminal, to keep traceability without being available for sending.
     * It validates the same fields as {@link #create}; only the expiration rule changes, which here is
     * required and not later than {@code now}. PENDING notifications keep their invariant.
     */
    public static Notification createExpired(Draft draft, Instant now) {
        Objects.requireNonNull(draft, "draft");
        Instant at = truncateToMicros(Objects.requireNonNull(now, "now"));
        if (draft.expiresAt() == null) {
            throw new IllegalArgumentException("expiresAt is required for an expired notification");
        }
        if (truncateToMicros(draft.expiresAt()).isAfter(at)) {
            throw new IllegalArgumentException("expiresAt must be before or equal to now for an expired notification");
        }
        // It is validated with a provisional future expiration and then the real one is set: it reuses all the rules.
        var probe = new Draft(draft.sourceEventId(), draft.sourceService(), draft.correlationId(), draft.companyId(),
            draft.referenceId(), draft.type(), draft.channel(), draft.recipient(), draft.templateKey(),
            draft.templateVersion(), at.plusSeconds(1));
        Notification expiredNotification = create(probe, at);
        expiredNotification.expiresAt = truncateToMicros(draft.expiresAt());
        expiredNotification.status = NotificationStatus.EXPIRED;
        return expiredNotification;
    }

    /** {@code true} if it has an expiration and {@code now} reached or passed it (it expires exactly at expiresAt). */
    public boolean isExpired(Instant now) {
        Objects.requireNonNull(now, "now");
        return expiresAt != null && !now.isBefore(expiresAt);
    }

    public boolean isPending() {
        return status == NotificationStatus.PENDING;
    }

    public boolean isTerminal() {
        return status.isTerminal();
    }

    /** PENDING → CANCELLED. A notification claimed by a worker (PROCESSING) is not cancelled here. */
    public void cancel(Instant now) {
        cancel(now, null);
    }

    /**
     * PENDING → CANCELLED with the reason in {@code lastErrorCode} (e.g. the invitation was closed or replaced
     * before this email was recorded).
     */
    public void cancel(Instant now, String reasonCode) {
        requirePending("cancelar");
        Instant at = validTransitionTime(now);
        this.status = NotificationStatus.CANCELLED;
        this.lastErrorCode = reasonCode;
        this.updatedAt = at;
    }

    /** PENDING → EXPIRED, only if it already reached {@code expiresAt}. */
    public void expire(Instant now) {
        requirePending("expirar");
        Instant at = validTransitionTime(now);
        if (!isExpired(now)) {
            throw new IllegalStateException("The notification has not expired");
        }
        this.status = NotificationStatus.EXPIRED;
        this.updatedAt = at;
    }

    private void requirePending(String action) {
        if (status != NotificationStatus.PENDING) {
            throw new IllegalStateException("Cannot " + action + " a notification in status " + status);
        }
    }

    /** It validates the instant before changing anything, so that a rejected transition leaves no partial state. */
    private Instant validTransitionTime(Instant now) {
        Instant at = truncateToMicros(Objects.requireNonNull(now, "now"));
        if (at.isBefore(createdAt)) {
            throw new IllegalArgumentException("now is before createdAt");
        }
        return at;
    }

    private static Long companyId(Long companyId, NotificationType type) {
        if (companyId == null) {
            if (type.requiresCompany()) {
                throw new IllegalArgumentException("companyId is required for " + type);
            }
            return null;
        }
        if (companyId <= 0) {
            throw new IllegalArgumentException("companyId must be greater than zero");
        }
        return companyId;
    }

    private static String referenceId(String referenceId, NotificationType type) {
        if (referenceId == null) {
            if (type.requiresReference()) {
                throw new IllegalArgumentException("referenceId is required for " + type);
            }
            return null;
        }
        return requireMatching(referenceId, "referenceId", REFERENCE_ID_MAX, TECHNICAL_ID);
    }

    private static Instant expiresAt(Instant expiresAt, NotificationType type, Instant createdAt) {
        if (expiresAt == null) {
            if (type.requiresExpiration()) {
                throw new IllegalArgumentException("expiresAt is required for " + type);
            }
            return null;
        }
        Instant value = truncateToMicros(expiresAt);
        if (!value.isAfter(createdAt)) {
            throw new IllegalArgumentException("expiresAt must be after createdAt");
        }
        return value;
    }

    private static <T> T requireValue(T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " is required");
        }
        return value;
    }

    private static String requireMatching(String value, String field, int max, Pattern pattern) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " is required");
        }
        if (value.length() > max) {
            throw new IllegalArgumentException(field + " excede " + max + " caracteres");
        }
        if (!pattern.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " has an invalid format");
        }
        return value;
    }

    private static Instant truncateToMicros(Instant value) {
        return value.truncatedTo(ChronoUnit.MICROS);
    }

    public UUID getId() { return id; }
    public UUID getSourceEventId() { return sourceEventId; }
    public String getSourceService() { return sourceService; }
    public String getCorrelationId() { return correlationId; }
    public Long getCompanyId() { return companyId; }
    public String getReferenceId() { return referenceId; }
    public NotificationType getType() { return type; }
    public NotificationChannel getChannel() { return channel; }
    public String getRecipient() { return recipient; }
    public String getTemplateKey() { return templateKey; }
    public Integer getTemplateVersion() { return templateVersion; }
    public NotificationStatus getStatus() { return status; }
    public Integer getAttempts() { return attempts; }
    public Instant getNextAttemptAt() { return nextAttemptAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getUpdatedAt() { return updatedAt; }
    public Instant getSentAt() { return sentAt; }
    public String getLastErrorCode() { return lastErrorCode; }
    public String getLockedBy() { return lockedBy; }
    public Instant getLockedUntil() { return lockedUntil; }
    public UUID getClaimId() { return claimId; }
    public Instant getDeliveryStartedAt() { return deliveryStartedAt; }
    public String getSmtpMessageId() { return smtpMessageId; }
    public Long getVersion() { return version; }

    /** Without recipient or correlationId: only technical identifiers and status. */
    @Override
    public String toString() {
        return "Notification[id=" + id + ", sourceEventId=" + sourceEventId + ", type=" + type + ", channel="
            + channel + ", templateKey=" + templateKey + ", templateVersion=" + templateVersion + ", status="
            + status + ", attempts=" + attempts + "]";
    }
}
