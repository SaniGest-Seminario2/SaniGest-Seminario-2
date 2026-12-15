package com.sanigest.notification.entity;

import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.enums.NotificationType;

import jakarta.persistence.*;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import com.sanigest.notification.policy.RecipientPolicy;

/**
 * Registro de entrega de una notificación por un canal a un destinatario.
 * <ul>
 *   <li>{@code id} identifica la entrega. Es distinto de {@code sourceEventId} (el {@code eventId} del evento
 *       Kafka que la originó) y de {@code referenceId} (el agregado de negocio, p. ej. la invitación).</li>
 *   <li>{@code companyId} y {@code referenceId} son referencias lógicas a otros servicios: no hay relaciones
 *       JPA ni claves foráneas entre bases de datos.</li>
 *   <li>Unicidad de la entrega: {@code (source_event_id, type, channel, recipient)}, ver
 *       {@code db/notifications.sql}. Un evento duplicado no puede crear una segunda entrega equivalente.</li>
 *   <li>{@code templateKey}/{@code templateVersion} identifican la plantilla; no se guarda el contenido
 *       renderizado, ni tokens, enlaces de invitación, claves o credenciales.</li>
 *   <li>{@code attempts}, {@code nextAttemptAt}, {@code lockedBy}/{@code lockedUntil}/{@code claimId},
 *       {@code lastErrorCode}, {@code deliveryStartedAt} y {@code smtpMessageId} los gestiona el worker de entrega
 *       ({@code NotificationClaimService}, {@code NotificationDeliveryStateService}) con SQL condicional sobre
 *       {@code claimId} (fencing token); la entidad no expone esas transiciones para no competir con él.</li>
 *   <li>{@code attempts} cuenta <b>reclamaciones</b> (se incrementa al reclamar), no conexiones SMTP.</li>
 *   <li>{@code deliveryStartedAt} se registra (y confirma) justo antes de llamar al servidor SMTP: distingue una
 *       reclamación abandonada antes del envío (recuperable) de una que pudo haber enviado (DELIVERY_UNKNOWN).</li>
 * </ul>
 * Todas las fechas son {@link Instant} truncados a microsegundos (precisión de PostgreSQL).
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

    /** Nombres de servicio en kebab-case: {@code company-service}. */
    private static final Pattern SERVICE_NAME = Pattern.compile("[a-z0-9]+(?:-[a-z0-9]+)*");
    /** Claves de plantilla: {@code company-invitation}, {@code invoice.created}. */
    private static final Pattern TEMPLATE_KEY = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");
    /** Identificadores técnicos: sin espacios ni caracteres de control. */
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

    /** Inicio de la última operación SMTP confirmado en PostgreSQL; {@code null} si no empezó o no fue aceptada. */
    @Column(name = "delivery_started_at")
    private Instant deliveryStartedAt;

    /** {@code Message-ID} enviado en el correo aceptado. Sin datos de negocio; no deduplica nada. */
    @Column(name = "smtp_message_id", length = SMTP_MESSAGE_ID_MAX)
    private String smtpMessageId;

    @Version
    @Column(nullable = false)
    private Long version;

    protected Notification() {}

    /**
     * Datos de origen de una nueva notificación. {@code correlationId}, {@code companyId},
     * {@code referenceId} y {@code expiresAt} pueden ser nulos salvo que el {@link NotificationType} los exija.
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
        /** Sin el destinatario: es un dato personal. */
        @Override
        public String toString() {
            return "Draft[sourceEventId=" + sourceEventId + ", sourceService=" + sourceService + ", type=" + type
                + ", channel=" + channel + ", templateKey=" + templateKey + ", templateVersion=" + templateVersion
                + "]";
        }
    }

    /**
     * Crea una notificación PENDING, elegible desde {@code now}, sin intentos, sin lease y sin error.
     *
     * @throws IllegalArgumentException si algún dato es inválido; el mensaje nombra el campo, no su valor
     */
    public static Notification create(Draft draft, Instant now) {
        Objects.requireNonNull(draft, "draft");
        Instant at = micros(Objects.requireNonNull(now, "now"));
        var n = new Notification();
        n.id = UUID.randomUUID();
        n.type = required(draft.type(), "type");
        n.channel = required(draft.channel(), "channel");
        n.sourceEventId = required(draft.sourceEventId(), "sourceEventId");
        n.sourceService = matching(draft.sourceService(), "sourceService", SOURCE_SERVICE_MAX, SERVICE_NAME);
        n.correlationId = draft.correlationId() == null ? null
            : matching(draft.correlationId(), "correlationId", CORRELATION_ID_MAX, TECHNICAL_ID);
        n.companyId = companyId(draft.companyId(), n.type);
        n.referenceId = referenceId(draft.referenceId(), n.type);
        n.recipient = RecipientPolicy.normalize(n.channel, draft.recipient());
        n.templateKey = matching(draft.templateKey(), "templateKey", TEMPLATE_KEY_MAX, TEMPLATE_KEY);
        if (draft.templateVersion() <= 0) {
            throw new IllegalArgumentException("templateVersion debe ser mayor que cero");
        }
        n.templateVersion = draft.templateVersion();
        n.expiresAt = expiresAt(draft.expiresAt(), n.type, at);
        n.status = NotificationStatus.PENDING;
        n.attempts = 0;
        n.nextAttemptAt = at;
        n.createdAt = at;
        n.updatedAt = at;
        return n;
    }

    /**
     * Registra una notificación que ya había vencido al recibirse ({@code now >= expiresAt}): nace
     * {@link NotificationStatus#EXPIRED}, terminal, para conservar la trazabilidad sin quedar disponible para
     * envío. Valida los mismos campos que {@link #create}; solo cambia la regla de expiración, que aquí es
     * obligatoria y no posterior a {@code now}. Las notificaciones PENDING conservan su invariante.
     */
    public static Notification createExpired(Draft draft, Instant now) {
        Objects.requireNonNull(draft, "draft");
        Instant at = micros(Objects.requireNonNull(now, "now"));
        if (draft.expiresAt() == null) {
            throw new IllegalArgumentException("expiresAt es obligatorio para una notificación expirada");
        }
        if (micros(draft.expiresAt()).isAfter(at)) {
            throw new IllegalArgumentException("expiresAt debe ser anterior o igual a now para una notificación expirada");
        }
        // Se valida con una expiración futura provisional y después se fija la real: reutiliza todas las reglas.
        var probe = new Draft(draft.sourceEventId(), draft.sourceService(), draft.correlationId(), draft.companyId(),
            draft.referenceId(), draft.type(), draft.channel(), draft.recipient(), draft.templateKey(),
            draft.templateVersion(), at.plusSeconds(1));
        Notification n = create(probe, at);
        n.expiresAt = micros(draft.expiresAt());
        n.status = NotificationStatus.EXPIRED;
        return n;
    }

    /** {@code true} si tiene expiración y {@code now} la alcanzó o superó (vence exactamente en expiresAt). */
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

    /** PENDING → CANCELLED. Una notificación reclamada por un worker (PROCESSING) no se cancela aquí. */
    public void cancel(Instant now) {
        cancel(now, null);
    }

    /**
     * PENDING → CANCELLED con el motivo en {@code lastErrorCode} (p. ej. la invitación se cerró o fue reemplazada
     * antes de registrarse este correo).
     */
    public void cancel(Instant now, String reasonCode) {
        requirePending("cancelar");
        Instant at = validTransitionTime(now);
        this.status = NotificationStatus.CANCELLED;
        this.lastErrorCode = reasonCode;
        this.updatedAt = at;
    }

    /** PENDING → EXPIRED, solo si ya alcanzó {@code expiresAt}. */
    public void expire(Instant now) {
        requirePending("expirar");
        Instant at = validTransitionTime(now);
        if (!isExpired(now)) {
            throw new IllegalStateException("La notificación no ha expirado");
        }
        this.status = NotificationStatus.EXPIRED;
        this.updatedAt = at;
    }

    private void requirePending(String action) {
        if (status != NotificationStatus.PENDING) {
            throw new IllegalStateException("No se puede " + action + " una notificación en estado " + status);
        }
    }

    /** Valida el instante antes de cambiar nada, para que una transición rechazada no deje estado parcial. */
    private Instant validTransitionTime(Instant now) {
        Instant at = micros(Objects.requireNonNull(now, "now"));
        if (at.isBefore(createdAt)) {
            throw new IllegalArgumentException("now es anterior a createdAt");
        }
        return at;
    }

    private static Long companyId(Long companyId, NotificationType type) {
        if (companyId == null) {
            if (type.requiresCompany()) {
                throw new IllegalArgumentException("companyId es obligatorio para " + type);
            }
            return null;
        }
        if (companyId <= 0) {
            throw new IllegalArgumentException("companyId debe ser mayor que cero");
        }
        return companyId;
    }

    private static String referenceId(String referenceId, NotificationType type) {
        if (referenceId == null) {
            if (type.requiresReference()) {
                throw new IllegalArgumentException("referenceId es obligatorio para " + type);
            }
            return null;
        }
        return matching(referenceId, "referenceId", REFERENCE_ID_MAX, TECHNICAL_ID);
    }

    private static Instant expiresAt(Instant expiresAt, NotificationType type, Instant createdAt) {
        if (expiresAt == null) {
            if (type.requiresExpiration()) {
                throw new IllegalArgumentException("expiresAt es obligatorio para " + type);
            }
            return null;
        }
        Instant value = micros(expiresAt);
        if (!value.isAfter(createdAt)) {
            throw new IllegalArgumentException("expiresAt debe ser posterior a createdAt");
        }
        return value;
    }

    private static <T> T required(T value, String field) {
        if (value == null) {
            throw new IllegalArgumentException(field + " es obligatorio");
        }
        return value;
    }

    private static String matching(String value, String field, int max, Pattern pattern) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " es obligatorio");
        }
        if (value.length() > max) {
            throw new IllegalArgumentException(field + " excede " + max + " caracteres");
        }
        if (!pattern.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " tiene un formato inválido");
        }
        return value;
    }

    private static Instant micros(Instant value) {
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

    /** Sin destinatario ni correlationId: solo identificadores técnicos y estado. */
    @Override
    public String toString() {
        return "Notification[id=" + id + ", sourceEventId=" + sourceEventId + ", type=" + type + ", channel="
            + channel + ", templateKey=" + templateKey + ", templateVersion=" + templateVersion + ", status="
            + status + ", attempts=" + attempts + "]";
    }
}
