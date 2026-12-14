package com.sanigest.company.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.enums.OutboxStatus;

/**
 * Operaciones del publicador sobre {@code outbox_events}, con SQL condicional. Todas incrementan
 * {@code version} para no romper el bloqueo optimista de la entidad. Deben ejecutarse dentro de una
 * transacción (las abren {@link OutboxClaimService} y {@link OutboxStateService}).
 */
public interface OutboxEventRepositoryCustom {

    /**
     * Reclama hasta {@code limit} eventos elegibles con {@code FOR UPDATE SKIP LOCKED}: PENDING vencidos y
     * PROCESSING con lease expirado, con {@code attempts < maxAttempts}. Les asigna PROCESSING, un
     * {@code claim_id} nuevo, {@code workerId}, el lease e incrementa {@code attempts}.
     */
    List<OutboxClaimedEvent> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit);

    /**
     * Pasa a FAILED hasta {@code limit} eventos elegibles que ya agotaron sus intentos (incluidos los
     * PROCESSING con lease vencido), para que ninguno quede bloqueado. Devuelve el estado previo de cada uno.
     */
    List<OutboxStatus> failExhausted(Instant now, int maxAttempts, int limit);

    /** PROCESSING → PUBLISHED, solo si {@code claimId} es la reclamación vigente. */
    boolean markPublished(UUID eventId, UUID claimId, Instant now);

    /** PROCESSING → PENDING con {@code nextAttemptAt}, solo si {@code claimId} es la reclamación vigente. */
    boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String error, Instant now);

    /** PROCESSING → FAILED, solo si {@code claimId} es la reclamación vigente. */
    boolean markFailed(UUID eventId, UUID claimId, String error, Instant now);
}
