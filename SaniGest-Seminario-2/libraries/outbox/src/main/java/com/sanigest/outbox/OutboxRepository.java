package com.sanigest.outbox;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SQL de {@code outbox_events}. Usa la conexión de la transacción activa (JPA o JDBC): debe llamarse dentro de una.
 * Las actualizaciones de resultado exigen {@code status = 'PROCESSING'} y el {@code claim_id} vigente: si devuelven
 * {@code false}, la reclamación ya fue sustituida (lease vencido y recuperado) y el estado no se toca.
 */
public class OutboxRepository {

    private static final String INSERT = """
        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                                   payload, status, attempts, next_attempt_at, created_at, updated_at)
        VALUES (:id, :aggregateType, :aggregateId, :eventType, :eventVersion, :topic, :partitionKey,
                CAST(:payload AS jsonb), 'PENDING', 0, :now, :now, :now)
        """;

    // FOR UPDATE SKIP LOCKED: varias instancias reclaman lotes disjuntos sin esperarse.
    private static final String CLAIM = """
        WITH candidates AS (
            SELECT id FROM outbox_events
            WHERE ((status = 'PENDING' AND next_attempt_at <= :now)
                OR (status = 'PROCESSING' AND locked_until <= :now))
              AND attempts < :maxAttempts
            ORDER BY next_attempt_at, created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE outbox_events e
        SET status = 'PROCESSING', locked_by = :workerId, locked_until = :leaseUntil, claim_id = gen_random_uuid(),
            attempts = e.attempts + 1, updated_at = :now
        FROM candidates c
        WHERE e.id = c.id
        RETURNING e.id, e.claim_id, e.event_type, e.topic, e.partition_key, e.payload::text AS payload, e.attempts,
                  e.next_attempt_at, e.created_at
        """;

    // Ningún evento queda bloqueado: los que agotaron sus intentos (también con lease vencido) pasan a FAILED.
    private static final String FAIL_EXHAUSTED = """
        WITH exhausted AS (
            SELECT id FROM outbox_events
            WHERE ((status = 'PENDING' AND next_attempt_at <= :now)
                OR (status = 'PROCESSING' AND locked_until <= :now))
              AND attempts >= :maxAttempts
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE outbox_events e
        SET status = 'FAILED', last_error = left('MAX_ATTEMPTS_EXCEEDED' || COALESCE(' last=' || e.last_error, ''), 1000),
            locked_by = NULL, locked_until = NULL, claim_id = NULL, updated_at = :now
        FROM exhausted x
        WHERE e.id = x.id
        """;

    private static final String CURRENT_CLAIM = " WHERE id = :id AND status = 'PROCESSING' AND claim_id = :claimId";

    private static final String MARK_PUBLISHED = """
        UPDATE outbox_events
        SET status = 'PUBLISHED', published_at = :now, last_error = NULL,
            locked_by = NULL, locked_until = NULL, claim_id = NULL, updated_at = :now
        """ + CURRENT_CLAIM;

    private static final String SCHEDULE_RETRY = """
        UPDATE outbox_events
        SET status = 'PENDING', next_attempt_at = :nextAttemptAt, last_error = :error,
            locked_by = NULL, locked_until = NULL, claim_id = NULL, updated_at = :now
        """ + CURRENT_CLAIM;

    private static final String MARK_FAILED = """
        UPDATE outbox_events
        SET status = 'FAILED', last_error = :error,
            locked_by = NULL, locked_until = NULL, claim_id = NULL, updated_at = :now
        """ + CURRENT_CLAIM;

    private final JdbcClient jdbc;

    public OutboxRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    void insert(OutboxMessage message, String payload, Instant now) {
        jdbc.sql(INSERT)
            .param("id", message.eventId())
            .param("aggregateType", message.aggregateType())
            .param("aggregateId", message.aggregateId())
            .param("eventType", message.eventType())
            .param("eventVersion", message.eventVersion())
            .param("topic", message.topic())
            .param("partitionKey", message.partitionKey())
            .param("payload", payload)
            .param("now", ts(now))
            .update();
    }

    /** Pasa a FAILED hasta {@code limit} eventos que agotaron sus intentos. Devuelve cuántos. */
    int failExhausted(Instant now, int maxAttempts, int limit) {
        return jdbc.sql(FAIL_EXHAUSTED).param("now", ts(now)).param("maxAttempts", maxAttempts).param("limit", limit)
            .update();
    }

    /** Reclama hasta {@code limit} eventos, en orden de llegada. */
    List<ClaimedMessage> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit) {
        record Row(ClaimedMessage message, OffsetDateTime nextAttemptAt, OffsetDateTime createdAt) {}
        return jdbc.sql(CLAIM)
            .param("workerId", workerId)
            .param("now", ts(now))
            .param("leaseUntil", ts(leaseUntil))
            .param("maxAttempts", maxAttempts)
            .param("limit", limit)
            .query((rs, n) -> new Row(new ClaimedMessage(rs.getObject("id", UUID.class),
                rs.getObject("claim_id", UUID.class), rs.getString("event_type"), rs.getString("topic"),
                rs.getString("partition_key"), rs.getString("payload"), rs.getInt("attempts")),
                rs.getObject("next_attempt_at", OffsetDateTime.class), rs.getObject("created_at", OffsetDateTime.class)))
            .list()
            .stream()
            // RETURNING no garantiza orden: se restaura el de la selección.
            .sorted((a, b) -> {
                int c = a.nextAttemptAt().compareTo(b.nextAttemptAt());
                if (c == 0) c = a.createdAt().compareTo(b.createdAt());
                return c != 0 ? c : a.message().eventId().compareTo(b.message().eventId());
            })
            .map(Row::message)
            .toList();
    }

    boolean markPublished(UUID eventId, UUID claimId, Instant now) {
        return jdbc.sql(MARK_PUBLISHED).param("id", eventId).param("claimId", claimId).param("now", ts(now)).update() == 1;
    }

    boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String error, Instant now) {
        return jdbc.sql(SCHEDULE_RETRY).param("id", eventId).param("claimId", claimId)
            .param("nextAttemptAt", ts(nextAttemptAt)).param("error", error).param("now", ts(now)).update() == 1;
    }

    boolean markFailed(UUID eventId, UUID claimId, String error, Instant now) {
        return jdbc.sql(MARK_FAILED).param("id", eventId).param("claimId", claimId)
            .param("error", error).param("now", ts(now)).update() == 1;
    }

    /** Misma precisión que las columnas (microsegundos), en UTC. */
    private static OffsetDateTime ts(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
