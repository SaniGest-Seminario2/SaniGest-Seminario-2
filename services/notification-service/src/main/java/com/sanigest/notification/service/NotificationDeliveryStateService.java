package com.sanigest.notification.service;

import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.repository.NotificationPayloadRepository;
import com.sanigest.notification.repository.NotificationRepository;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.dtos.EmailDeliveryResult;

/**
 * Transiciones de una notificación reclamada, cada una en su propia transacción corta. Todas exigen
 * {@code status = PROCESSING} y el {@code claimId} vigente (fencing token): si devuelven {@code false}, la reclamación
 * ya no era la vigente (lease recuperado, notificación cerrada) y el estado actual no se modifica.
 * <p>
 * El fencing token protege las escrituras en PostgreSQL; no puede cancelar retroactivamente una conversación SMTP ya
 * iniciada.
 */
@Service
public class NotificationDeliveryStateService {

    /** Códigos permitidos en {@code last_error_code}: enumerados del servicio y nombres simples de clase. */
    private static final Pattern SAFE_CODE = Pattern.compile("[A-Za-z0-9_.:]{1," + Notification.LAST_ERROR_CODE_MAX + "}");
    /** {@code <uuid@dominio>} como lo genera {@link SmtpEmailSender}; cualquier otra forma no se guarda. */
    private static final Pattern SAFE_MESSAGE_ID = Pattern.compile("<[A-Za-z0-9._-]{1,128}@[A-Za-z0-9.-]{1,120}>");
    static final String UNKNOWN_ERROR = "UNKNOWN_ERROR";

    private final NotificationRepository notifications;
    private final NotificationPayloadRepository payloads;
    private final Clock clock;

    public NotificationDeliveryStateService(NotificationRepository notifications, NotificationPayloadRepository payloads,
                                            Clock clock) {
        this.notifications = Objects.requireNonNull(notifications, "notifications");
        this.payloads = Objects.requireNonNull(payloads, "payloads");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    /**
     * Registra de forma durable que la operación SMTP va a empezar. Comprueba de nuevo la reclamación, el lease y la
     * expiración. Debe confirmarse <b>antes</b> de llamar a {@code EmailSender}.
     * <p>
     * Si el proceso cae tras este commit y antes de hablar con SMTP, la recuperación lo tratará como DELIVERY_UNKNOWN:
     * es un estado ambiguo conservador. Este registro reduce la ventana de incertidumbre, no la elimina.
     *
     * @return {@code false} si la reclamación ya no es válida, el lease venció o la notificación expiró
     */
    @Transactional
    public boolean markDeliveryStarted(UUID notificationId, UUID claimId) {
        return notifications.markDeliveryStarted(id(notificationId), claim(claimId), now());
    }

    /**
     * PROCESSING → SENT tras la aceptación SMTP y, <b>en la misma transacción</b>, eliminación del material cifrado.
     * Si cualquiera de las dos falla, no se confirma ninguna (el correo ya aceptado no se puede deshacer).
     */
    @Transactional
    public boolean markSent(UUID notificationId, UUID claimId, EmailDeliveryResult result) {
        Objects.requireNonNull(result, "result");
        Instant now = now();
        Instant sentAt = result.acceptedAt().truncatedTo(ChronoUnit.MICROS);
        boolean updated = notifications.markSent(id(notificationId), claim(claimId), sentAt, messageId(result.messageId()), now);
        if (updated) {
            payloads.clearProtectedData(notificationId, now);
        }
        return updated;
    }

    /**
     * PROCESSING → PENDING en {@code nextAttemptAt}. Solo para fallos en los que consta que el servidor no aceptó el
     * mensaje: reinicia el marcador de inicio de entrega. Conserva el material cifrado para el próximo intento.
     */
    @Transactional
    public boolean scheduleRetry(UUID notificationId, UUID claimId, Instant nextAttemptAt, String errorCode,
                                 boolean refundAttempt) {
        Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
        return notifications.scheduleRetry(id(notificationId), claim(claimId), nextAttemptAt, sanitize(errorCode),
            refundAttempt, now());
    }

    /** PROCESSING → FAILED. Conserva el registro histórico; el material cifrado lo retira la limpieza al vencer. */
    @Transactional
    public boolean markFailed(UUID notificationId, UUID claimId, String errorCode) {
        return notifications.markFailed(id(notificationId), claim(claimId), sanitize(errorCode), now());
    }

    /**
     * PROCESSING → EXPIRED y eliminación del material cifrado en la misma transacción. Solo debe llamarse cuando consta
     * que no hay entrega externa ambigua.
     */
    @Transactional
    public boolean markExpired(UUID notificationId, UUID claimId, String errorCode) {
        Instant now = now();
        boolean updated = notifications.markExpired(id(notificationId), claim(claimId), sanitize(errorCode), now);
        if (updated) {
            payloads.clearProtectedData(notificationId, now);
        }
        return updated;
    }

    /**
     * PROCESSING → DELIVERY_UNKNOWN. No se reprograma: el material cifrado se conserva solo hasta que la invitación
     * vence (lo retira la limpieza) para una eventual revisión autorizada; nunca para reenviar automáticamente.
     */
    @Transactional
    public boolean markDeliveryUnknown(UUID notificationId, UUID claimId, String errorCode) {
        return notifications.markDeliveryUnknown(id(notificationId), claim(claimId), sanitize(errorCode), now());
    }

    /**
     * Una reclamación perdida recibió la aceptación SMTP después de que la recuperación marcara DELIVERY_UNKNOWN. No
     * cambia el estado: guarda el Message-ID como evidencia sanitizada para una revisión autorizada.
     */
    @Transactional
    public boolean recordLateAcceptance(UUID notificationId, EmailDeliveryResult result) {
        Objects.requireNonNull(result, "result");
        String messageId = messageId(result.messageId());
        return messageId != null && notifications.recordLateAcceptance(id(notificationId), messageId, now());
    }

    /** Solo códigos con caracteres seguros; cualquier otra cosa se sustituye, nunca se guarda tal cual. */
    static String sanitize(String errorCode) {
        if (errorCode == null || !SAFE_CODE.matcher(errorCode).matches()) {
            return UNKNOWN_ERROR;
        }
        return errorCode;
    }

    static String messageId(String value) {
        return value != null && value.length() <= Notification.SMTP_MESSAGE_ID_MAX && SAFE_MESSAGE_ID.matcher(value).matches()
            ? value : null;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static UUID id(UUID notificationId) {
        return Objects.requireNonNull(notificationId, "notificationId");
    }

    private static UUID claim(UUID claimId) {
        return Objects.requireNonNull(claimId, "claimId");
    }
}
