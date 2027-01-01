package com.sanigest.outbox.repository;

import com.sanigest.outbox.dtos.ClaimedMessage;
import com.sanigest.outbox.dtos.OutboxMessage;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * SQL for {@code outbox_events}. It uses the active transaction's connection (JPA or JDBC): it must be called
 * inside one.
 * The result updates require {@code status = 'PROCESSING'} and the current {@code claim_id}: if they return
 * {@code false}, the claim was already replaced (lease expired and recovered) and the status is not touched.
 */
public class OutboxRepository {

    private static final String INSERT = """
        INSERT INTO outbox_events (id, aggregate_type, aggregate_id, event_type, event_version, topic, partition_key,
                                   payload, status, attempts, next_attempt_at, created_at, updated_at)
        VALUES (:id, :aggregateType, :aggregateId, :eventType, :eventVersion, :topic, :partitionKey,
                CAST(:payload AS jsonb), 'PENDING', 0, :now, :now, :now)
        """;

    // FOR UPDATE SKIP LOCKED: several instances claim disjoint batches without waiting for each other.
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

    // No event stays locked: those that used up their attempts move to FAILED. LEASE_EXPIRED means that nobody recorded
    // the last attempt's result, so Kafka may have received the event.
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
        SET status = 'FAILED',
            last_error = CASE WHEN e.status = 'PROCESSING' THEN 'LEASE_EXPIRED_MAX_ATTEMPTS'
                ELSE left('MAX_ATTEMPTS_EXCEEDED' || COALESCE(' last=' || e.last_error, ''), 1000) END,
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

    public void insert(OutboxMessage message, String payload, Instant now) {
        jdbc.sql(INSERT)
            .param("id", message.eventId())
            .param("aggregateType", message.aggregateType())
            .param("aggregateId", message.aggregateId())
            .param("eventType", message.eventType())
            .param("eventVersion", message.eventVersion())
            .param("topic", message.topic())
            .param("partitionKey", message.partitionKey())
            .param("payload", payload)
            .param("now", toUtc(now))
            .update();
    }

    /** Moves to FAILED up to {@code limit} events that used up their attempts. Returns how many. */
    public int failExhausted(Instant now, int maxAttempts, int limit) {
        return jdbc.sql(FAIL_EXHAUSTED).param("now", toUtc(now)).param("maxAttempts", maxAttempts).param("limit", limit)
            .update();
    }

    /** Claims up to {@code limit} events, in order of arrival. */
    public List<ClaimedMessage> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit) {
        record Row(ClaimedMessage message, OffsetDateTime nextAttemptAt, OffsetDateTime createdAt) {}
        return jdbc.sql(CLAIM)
            .param("workerId", workerId)
            .param("now", toUtc(now))
            .param("leaseUntil", toUtc(leaseUntil))
            .param("maxAttempts", maxAttempts)
            .param("limit", limit)
            .query((resultSet, rowNumber) -> new Row(new ClaimedMessage(resultSet.getObject("id", UUID.class),
                resultSet.getObject("claim_id", UUID.class), resultSet.getString("event_type"),
                resultSet.getString("topic"),
                resultSet.getString("partition_key"), resultSet.getString("payload"), resultSet.getInt("attempts")),
                resultSet.getObject("next_attempt_at", OffsetDateTime.class),
                resultSet.getObject("created_at", OffsetDateTime.class)))
            .list()
            .stream()
            // RETURNING does not guarantee order: the selection's order is restored.
            .sorted((left, right) -> {
                int byAttempt = left.nextAttemptAt().compareTo(right.nextAttemptAt());
                if (byAttempt == 0) byAttempt = left.createdAt().compareTo(right.createdAt());
                return byAttempt != 0 ? byAttempt : left.message().eventId().compareTo(right.message().eventId());
            })
            .map(Row::message)
            .toList();
    }

    public boolean markPublished(UUID eventId, UUID claimId, Instant now) {
        return jdbc.sql(MARK_PUBLISHED).param("id", eventId).param("claimId", claimId).param("now", toUtc(now))
            .update() == 1;
    }

    public boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String error, Instant now) {
        return jdbc.sql(SCHEDULE_RETRY).param("id", eventId).param("claimId", claimId)
            .param("nextAttemptAt", toUtc(nextAttemptAt)).param("error", error).param("now", toUtc(now)).update() == 1;
    }

    public boolean markFailed(UUID eventId, UUID claimId, String error, Instant now) {
        return jdbc.sql(MARK_FAILED).param("id", eventId).param("claimId", claimId)
            .param("error", error).param("now", toUtc(now)).update() == 1;
    }

    /** Same precision as the columns (microseconds), in UTC. */
    private static OffsetDateTime toUtc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
