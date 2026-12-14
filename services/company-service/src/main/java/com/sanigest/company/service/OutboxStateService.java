package com.sanigest.company.service;

import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.repository.OutboxEventRepository;

/**
 * Registra el resultado de una publicación, cada uno en su propia transacción corta. Todas las
 * actualizaciones exigen {@code status = PROCESSING} y el {@code claimId} vigente (fencing token): si devuelven
 * {@code false}, la reclamación ya no era la vigente (lease recuperado por otro worker, o evento ya cerrado) y
 * el estado actual no se modifica.
 */
@Service
public class OutboxStateService {

    /** Códigos permitidos en {@code last_error}: sin espacios libres ni texto arbitrario de excepciones. */
    private static final Pattern SAFE_ERROR = Pattern.compile("[A-Za-z0-9_.:=$ -]{1,200}");
    static final String UNKNOWN_ERROR = "UNKNOWN";

    private final OutboxEventRepository repository;
    private final Clock clock;

    public OutboxStateService(OutboxEventRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional
    public boolean markPublished(UUID eventId, UUID claimId) {
        return repository.markPublished(id(eventId), claim(claimId), now());
    }

    @Transactional
    public boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String errorCode) {
        Objects.requireNonNull(nextAttemptAt, "nextAttemptAt");
        return repository.scheduleRetry(id(eventId), claim(claimId), nextAttemptAt, sanitize(errorCode), now());
    }

    @Transactional
    public boolean markFailed(UUID eventId, UUID claimId, String errorCode) {
        return repository.markFailed(id(eventId), claim(claimId), sanitize(errorCode), now());
    }

    /** Solo códigos con caracteres seguros; cualquier otra cosa se sustituye, nunca se guarda tal cual. */
    public static String sanitize(String errorCode) {
        if (errorCode == null || !SAFE_ERROR.matcher(errorCode).matches()) {
            return UNKNOWN_ERROR;
        }
        return errorCode;
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }

    private static UUID id(UUID eventId) {
        return Objects.requireNonNull(eventId, "eventId");
    }

    private static UUID claim(UUID claimId) {
        return Objects.requireNonNull(claimId, "claimId");
    }
}
