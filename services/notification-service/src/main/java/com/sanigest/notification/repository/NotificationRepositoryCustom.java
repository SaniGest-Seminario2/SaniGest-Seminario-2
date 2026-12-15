package com.sanigest.notification.repository;

import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.enums.NotificationStatus;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Operaciones del Delivery Worker sobre {@code notifications}, con SQL condicional. Todas incrementan {@code version}
 * para no romper el bloqueo optimista de la entidad y ninguna carga entidades (no queda contexto de persistencia
 * desactualizado). Deben ejecutarse dentro de una transacción: las abren {@code NotificationClaimService} y
 * {@code NotificationDeliveryStateService}.
 * <p>
 * <b>Fencing</b>: las transiciones de un worker exigen {@code status = 'PROCESSING' AND claim_id = :claimId}. Devuelven
 * {@code false} si la reclamación ya no es la vigente; en ese caso no modifican nada.
 */
public interface NotificationRepositoryCustom {

    /**
     * Reclama hasta {@code limit} notificaciones con {@code FOR UPDATE SKIP LOCKED}, en orden
     * {@code (next_attempt_at, created_at, id)}: PENDING vencidas y PROCESSING con lease vencido que <b>no</b> habían
     * iniciado SMTP, siempre con {@code attempts < maxAttempts} y vigentes ({@code expires_at > now}). Les asigna
     * PROCESSING, {@code workerId}, un {@code claim_id} nuevo y el lease, e incrementa {@code attempts}.
     */
    List<ClaimedNotification> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit);

    /**
     * Política opcional ({@code retry-ambiguous-delivery=true}): devuelve a PENDING las PROCESSING con lease vencido que
     * sí habían iniciado SMTP, vigentes y con intentos restantes. Puede duplicar correos.
     *
     * @return filas afectadas
     */
    int requeueAbandonedDeliveries(Instant now, int maxAttempts, int limit);

    /**
     * PROCESSING con lease vencido que habían iniciado SMTP → DELIVERY_UNKNOWN (el correo pudo enviarse). Aplica
     * aunque la invitación haya expirado: la expiración no oculta una entrega ambigua.
     *
     * @return filas afectadas
     */
    int markAbandonedDeliveriesUnknown(Instant now, int limit);

    /**
     * Vencidas sin entrega externa ambigua → EXPIRED: PENDING con {@code expires_at <= now} y PROCESSING con lease
     * vencido que no iniciaron SMTP.
     *
     * @return ids expirados (para eliminar su material cifrado en la misma transacción)
     */
    List<UUID> expireUndelivered(Instant now, int limit);

    /**
     * Elegibles que agotaron sus intentos (PENDING vencidas o PROCESSING abandonadas antes de SMTP) → FAILED.
     *
     * @return estado previo de cada una
     */
    List<NotificationStatus> failExhausted(Instant now, int maxAttempts, int limit);

    /**
     * Registra que la operación SMTP va a empezar: solo con la reclamación vigente, el lease sin vencer, la notificación
     * sin expirar y sin un inicio previo.
     */
    boolean markDeliveryStarted(UUID id, UUID claimId, Instant now);

    /** PROCESSING → SENT con la aceptación SMTP. Libera el lease y limpia el último error. */
    boolean markSent(UUID id, UUID claimId, Instant sentAt, String smtpMessageId, Instant now);

    /**
     * PROCESSING → PENDING con {@code nextAttemptAt}. Solo para fallos con no aceptación cierta: borra
     * {@code delivery_started_at}. {@code refundAttempt} devuelve el intento consumido (decisiones de configuración).
     */
    boolean scheduleRetry(UUID id, UUID claimId, Instant nextAttemptAt, String errorCode, boolean refundAttempt, Instant now);

    /** PROCESSING → FAILED. Conserva {@code delivery_started_at} para trazabilidad. */
    boolean markFailed(UUID id, UUID claimId, String errorCode, Instant now);

    /** PROCESSING → EXPIRED. Solo si consta que el servidor SMTP no aceptó el mensaje; borra {@code delivery_started_at}. */
    boolean markExpired(UUID id, UUID claimId, String errorCode, Instant now);

    /** PROCESSING → DELIVERY_UNKNOWN. Exige un inicio de entrega registrado. */
    boolean markDeliveryUnknown(UUID id, UUID claimId, String errorCode, Instant now);

    /**
     * Resultado tardío: una reclamación perdida recibió la aceptación SMTP después de que la notificación pasara a
     * DELIVERY_UNKNOWN. No cambia el estado; guarda el Message-ID como evidencia para una revisión autorizada.
     */
    boolean recordLateAcceptance(UUID id, String smtpMessageId, Instant now);
}
