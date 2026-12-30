package com.sanigest.company.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.company.dtos.OutboxClaimedEvent;
import com.sanigest.company.enums.OutboxStatus;

/**
 * JDBC implementation of {@link OutboxEventRepositoryCustom}. It uses the same connection as JPA within
 * the active transaction. It loads no entities: there is no persistence context that could become
 * outdated.
 */
@Transactional(propagation = Propagation.MANDATORY)
public class OutboxEventRepositoryCustomImpl implements OutboxEventRepositoryCustom {

    // A single statement: it locks candidates skipping those already locked by another transaction and
    // persists the claim before the commit. PostgreSQL reevaluates the WHERE after obtaining the lock, so
    // a row claimed and committed by another worker in the meantime is no longer selected.
    private static final String CLAIM = """
        WITH candidates AS (
            SELECT id, status AS previous_status
            FROM outbox_events
            WHERE ((status = 'PENDING' AND next_attempt_at <= :now)
                OR (status = 'PROCESSING' AND locked_until <= :now))
              AND attempts < :maxAttempts
            ORDER BY next_attempt_at, created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE outbox_events e
        SET status = 'PROCESSING',
            locked_by = :workerId,
            locked_until = :leaseUntil,
            claim_id = gen_random_uuid(),
            attempts = e.attempts + 1,
            updated_at = :now,
            version = e.version + 1
        FROM candidates c
        WHERE e.id = c.id
        RETURNING e.id, e.claim_id, e.event_type, e.event_version, e.aggregate_type, e.aggregate_id, e.topic,
                  e.partition_key, e.payload::text AS payload, e.attempts, e.locked_until, e.next_attempt_at,
                  e.created_at, c.previous_status
        """;

    private static final String FAIL_EXHAUSTED = """
        WITH exhausted AS (
            SELECT id, status AS previous_status
            FROM outbox_events
            WHERE ((status = 'PENDING' AND next_attempt_at <= :now)
                OR (status = 'PROCESSING' AND locked_until <= :now))
              AND attempts >= :maxAttempts
            ORDER BY next_attempt_at, created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE outbox_events e
        SET status = 'FAILED',
            last_error = left(CASE WHEN x.previous_status = 'PROCESSING' THEN 'LEASE_EXPIRED_MAX_ATTEMPTS'
                                   ELSE 'MAX_ATTEMPTS_EXCEEDED' END
                              || COALESCE(' last=' || e.last_error, ''), 1000),
            locked_by = NULL,
            locked_until = NULL,
            claim_id = NULL,
            updated_at = :now,
            version = e.version + 1
        FROM exhausted x
        WHERE e.id = x.id
        RETURNING x.previous_status
        """;

    private static final String CURRENT_CLAIM = " WHERE id = :id AND status = 'PROCESSING' AND claim_id = :claimId";

    private static final String MARK_PUBLISHED = """
        UPDATE outbox_events
        SET status = 'PUBLISHED', published_at = :now, last_error = NULL,
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = version + 1
        """ + CURRENT_CLAIM;

    private static final String SCHEDULE_RETRY = """
        UPDATE outbox_events
        SET status = 'PENDING', next_attempt_at = :nextAttemptAt, last_error = :error,
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = version + 1
        """ + CURRENT_CLAIM;

    private static final String MARK_FAILED = """
        UPDATE outbox_events
        SET status = 'FAILED', last_error = :error,
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = version + 1
        """ + CURRENT_CLAIM;

    private final JdbcClient jdbc;

    public OutboxEventRepositoryCustomImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<OutboxClaimedEvent> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Row> rows = jdbc.sql(CLAIM)
            .param("workerId", workerId)
            .param("now", ts(now))
            .param("leaseUntil", ts(leaseUntil))
            .param("maxAttempts", maxAttempts)
            .param("limit", limit)
            .query(OutboxEventRepositoryCustomImpl::row)
            .list();
        // RETURNING does not guarantee order: the selection's deterministic order is restored.
        return rows.stream()
            .sorted(Comparator.comparing(Row::nextAttemptAt).thenComparing(Row::createdAt).thenComparing(r -> r.event().eventId()))
            .map(Row::event)
            .toList();
    }

    @Override
    public List<OutboxStatus> failExhausted(Instant now, int maxAttempts, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.sql(FAIL_EXHAUSTED)
            .param("now", ts(now))
            .param("maxAttempts", maxAttempts)
            .param("limit", limit)
            .query((rs, n) -> OutboxStatus.valueOf(rs.getString("previous_status")))
            .list();
    }

    @Override
    public boolean markPublished(UUID eventId, UUID claimId, Instant now) {
        return jdbc.sql(MARK_PUBLISHED).param("id", eventId).param("claimId", claimId).param("now", ts(now)).update() == 1;
    }

    @Override
    public boolean scheduleRetry(UUID eventId, UUID claimId, Instant nextAttemptAt, String error, Instant now) {
        return jdbc.sql(SCHEDULE_RETRY).param("id", eventId).param("claimId", claimId)
            .param("nextAttemptAt", ts(nextAttemptAt)).param("error", error).param("now", ts(now)).update() == 1;
    }

    @Override
    public boolean markFailed(UUID eventId, UUID claimId, String error, Instant now) {
        return jdbc.sql(MARK_FAILED).param("id", eventId).param("claimId", claimId)
            .param("error", error).param("now", ts(now)).update() == 1;
    }

    private record Row(OutboxClaimedEvent event, Instant nextAttemptAt, Instant createdAt) {}

    private static Row row(ResultSet rs, int n) throws SQLException {
        var event = new OutboxClaimedEvent(
            rs.getObject("id", UUID.class),
            rs.getObject("claim_id", UUID.class),
            rs.getString("event_type"),
            rs.getInt("event_version"),
            rs.getString("aggregate_type"),
            rs.getString("aggregate_id"),
            rs.getString("topic"),
            rs.getString("partition_key"),
            rs.getString("payload"),
            rs.getInt("attempts"),
            instant(rs, "locked_until"),
            OutboxStatus.PROCESSING.name().equals(rs.getString("previous_status"))
        );
        return new Row(event, instant(rs, "next_attempt_at"), instant(rs, "created_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        return rs.getObject(column, OffsetDateTime.class).toInstant();
    }

    /** Same precision as the columns (microseconds) and in UTC. */
    private static OffsetDateTime ts(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
