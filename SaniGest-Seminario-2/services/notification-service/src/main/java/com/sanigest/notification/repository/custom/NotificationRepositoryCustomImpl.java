package com.sanigest.notification.repository.custom;

import com.sanigest.notification.dtos.ClaimedNotification;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;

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

/**
 * JDBC implementation of {@link NotificationRepositoryCustom}. It uses the active JPA transaction's
 * connection ({@link Propagation#MANDATORY}). Same pattern as Company Service's Outbox Publisher.
 */
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationRepositoryCustomImpl implements NotificationRepositoryCustom {

    // A single statement: it locks candidates skipping those locked by another transaction and persists the claim
    // before the commit. PostgreSQL re-evaluates the WHERE after obtaining the lock: a row claimed and committed by
    // another worker in the meantime is no longer selected.
    private static final String CLAIM = """
        WITH candidates AS (
            SELECT id, status AS previous_status
            FROM notifications
            WHERE ((status = 'PENDING' AND next_attempt_at <= :now)
                OR (status = 'PROCESSING' AND locked_until <= :now AND delivery_started_at IS NULL))
              AND attempts < :maxAttempts
              AND (expires_at IS NULL OR expires_at > :now)
            ORDER BY next_attempt_at, created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE notifications n
        SET status = 'PROCESSING',
            locked_by = :workerId,
            locked_until = :leaseUntil,
            claim_id = gen_random_uuid(),
            attempts = n.attempts + 1,
            updated_at = :now,
            version = n.version + 1
        FROM candidates c
        WHERE n.id = c.id
        RETURNING n.id, n.claim_id, n.type, n.channel, n.attempts, n.locked_until, n.expires_at, n.next_attempt_at,
                  n.created_at, c.previous_status
        """;

    private static final String ABANDONED_STARTED = """
            SELECT id
            FROM notifications
            WHERE status = 'PROCESSING' AND locked_until <= :now AND delivery_started_at IS NOT NULL
        """;

    private static final String REQUEUE_STARTED = """
        WITH abandoned AS (
        """ + ABANDONED_STARTED + """
              AND attempts < :maxAttempts
              AND (expires_at IS NULL OR expires_at > :now)
            ORDER BY locked_until, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE notifications n
        SET status = 'PENDING', next_attempt_at = :now, delivery_started_at = NULL,
            last_error_code = 'LEASE_EXPIRED_AFTER_DELIVERY_START',
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = n.version + 1
        FROM abandoned a
        WHERE n.id = a.id
        """;

    private static final String UNKNOWN_STARTED = """
        WITH abandoned AS (
        """ + ABANDONED_STARTED + """
            ORDER BY locked_until, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE notifications n
        SET status = 'DELIVERY_UNKNOWN',
            last_error_code = 'LEASE_EXPIRED_AFTER_DELIVERY_START',
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = n.version + 1
        FROM abandoned a
        WHERE n.id = a.id
        """;

    private static final String EXPIRE = """
        WITH expired AS (
            SELECT id
            FROM notifications
            WHERE expires_at <= :now
              AND (status = 'PENDING'
                OR (status = 'PROCESSING' AND locked_until <= :now AND delivery_started_at IS NULL))
            ORDER BY expires_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE notifications n
        SET status = 'EXPIRED', last_error_code = 'NOTIFICATION_EXPIRED', delivery_started_at = NULL,
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = n.version + 1
        FROM expired e
        WHERE n.id = e.id
        RETURNING n.id
        """;

    private static final String FAIL_EXHAUSTED = """
        WITH exhausted AS (
            SELECT id, status AS previous_status
            FROM notifications
            WHERE ((status = 'PENDING' AND next_attempt_at <= :now)
                OR (status = 'PROCESSING' AND locked_until <= :now AND delivery_started_at IS NULL))
              AND attempts >= :maxAttempts
            ORDER BY next_attempt_at, created_at, id
            LIMIT :limit
            FOR UPDATE SKIP LOCKED
        )
        UPDATE notifications n
        SET status = 'FAILED',
            last_error_code = CASE WHEN x.previous_status = 'PROCESSING' THEN 'LEASE_EXPIRED_MAX_ATTEMPTS'
                                   ELSE 'MAX_ATTEMPTS_EXCEEDED' END,
            locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = :now, version = n.version + 1
        FROM exhausted x
        WHERE n.id = x.id
        RETURNING x.previous_status
        """;

    private static final String CURRENT_CLAIM = " WHERE id = :id AND status = 'PROCESSING' AND claim_id = :claimId";
    private static final String RELEASE = " locked_by = NULL, locked_until = NULL, claim_id = NULL, updated_at = :now, version = version + 1";

    private static final String MARK_DELIVERY_STARTED = """
        UPDATE notifications
        SET delivery_started_at = :now, updated_at = :now, version = version + 1
        """ + CURRENT_CLAIM + """
          AND locked_until > :now
          AND delivery_started_at IS NULL
          AND (expires_at IS NULL OR expires_at > :now)
        """;

    private static final String MARK_SENT = """
        UPDATE notifications
        SET status = 'SENT', sent_at = :sentAt, smtp_message_id = :messageId, last_error_code = NULL,
        """ + RELEASE + CURRENT_CLAIM;

    private static final String SCHEDULE_RETRY = """
        UPDATE notifications
        SET status = 'PENDING', next_attempt_at = :nextAttemptAt, last_error_code = :errorCode,
            delivery_started_at = NULL, attempts = attempts - :refund,
        """ + RELEASE + CURRENT_CLAIM;

    private static final String MARK_FAILED = """
        UPDATE notifications
        SET status = 'FAILED', last_error_code = :errorCode,
        """ + RELEASE + CURRENT_CLAIM;

    private static final String MARK_EXPIRED = """
        UPDATE notifications
        SET status = 'EXPIRED', last_error_code = :errorCode, delivery_started_at = NULL,
        """ + RELEASE + CURRENT_CLAIM;

    private static final String MARK_DELIVERY_UNKNOWN = """
        UPDATE notifications
        SET status = 'DELIVERY_UNKNOWN', last_error_code = :errorCode,
        """ + RELEASE + CURRENT_CLAIM + " AND delivery_started_at IS NOT NULL";

    private static final String RECORD_LATE_ACCEPTANCE = """
        UPDATE notifications
        SET smtp_message_id = :messageId, last_error_code = 'LATE_SMTP_ACCEPTANCE', updated_at = :now,
            version = version + 1
        WHERE id = :id AND status = 'DELIVERY_UNKNOWN' AND smtp_message_id IS NULL
        """;

    private final JdbcClient jdbc;

    public NotificationRepositoryCustomImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ClaimedNotification> claim(String workerId, Instant now, Instant leaseUntil, int maxAttempts, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        List<Row> rows = jdbc.sql(CLAIM)
            .param("workerId", workerId)
            .param("now", toUtc(now))
            .param("leaseUntil", toUtc(leaseUntil))
            .param("maxAttempts", maxAttempts)
            .param("limit", limit)
            .query(NotificationRepositoryCustomImpl::mapRow)
            .list();
        // RETURNING does not guarantee order: the selection's deterministic order is restored.
        return rows.stream()
            .sorted(Comparator.comparing(Row::nextAttemptAt).thenComparing(Row::createdAt)
                .thenComparing(row -> row.claimed().notificationId()))
            .map(Row::claimed)
            .toList();
    }

    @Override
    public int requeueAbandonedDeliveries(Instant now, int maxAttempts, int limit) {
        if (limit <= 0) {
            return 0;
        }
        return jdbc.sql(REQUEUE_STARTED).param("now", toUtc(now)).param("maxAttempts", maxAttempts)
            .param("limit", limit)
            .update();
    }

    @Override
    public int markAbandonedDeliveriesUnknown(Instant now, int limit) {
        if (limit <= 0) {
            return 0;
        }
        return jdbc.sql(UNKNOWN_STARTED).param("now", toUtc(now)).param("limit", limit).update();
    }

    @Override
    public List<UUID> expireUndelivered(Instant now, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.sql(EXPIRE).param("now", toUtc(now)).param("limit", limit)
            .query((resultSet, rowNumber) -> resultSet.getObject("id", UUID.class)).list();
    }

    @Override
    public List<NotificationStatus> failExhausted(Instant now, int maxAttempts, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        return jdbc.sql(FAIL_EXHAUSTED).param("now", toUtc(now)).param("maxAttempts", maxAttempts).param("limit", limit)
            .query((resultSet, rowNumber) -> NotificationStatus.valueOf(resultSet.getString("previous_status"))).list();
    }

    @Override
    public boolean markDeliveryStarted(UUID id, UUID claimId, Instant now) {
        return jdbc.sql(MARK_DELIVERY_STARTED).param("id", id).param("claimId", claimId).param("now", toUtc(now))
            .update() == 1;
    }

    @Override
    public boolean markSent(UUID id, UUID claimId, Instant sentAt, String smtpMessageId, Instant now) {
        return jdbc.sql(MARK_SENT).param("id", id).param("claimId", claimId).param("sentAt", toUtc(sentAt))
            .param("messageId", smtpMessageId).param("now", toUtc(now)).update() == 1;
    }

    @Override
    public boolean scheduleRetry(UUID id, UUID claimId, Instant nextAttemptAt, String errorCode, boolean refundAttempt,
                                 Instant now) {
        return jdbc.sql(SCHEDULE_RETRY).param("id", id).param("claimId", claimId)
            .param("nextAttemptAt", toUtc(nextAttemptAt)).param("errorCode", errorCode)
            .param("refund", refundAttempt ? 1 : 0)
            .param("now", toUtc(now)).update() == 1;
    }

    @Override
    public boolean markFailed(UUID id, UUID claimId, String errorCode, Instant now) {
        return jdbc.sql(MARK_FAILED).param("id", id).param("claimId", claimId).param("errorCode", errorCode)
            .param("now", toUtc(now)).update() == 1;
    }

    @Override
    public boolean markExpired(UUID id, UUID claimId, String errorCode, Instant now) {
        return jdbc.sql(MARK_EXPIRED).param("id", id).param("claimId", claimId).param("errorCode", errorCode)
            .param("now", toUtc(now)).update() == 1;
    }

    @Override
    public boolean markDeliveryUnknown(UUID id, UUID claimId, String errorCode, Instant now) {
        return jdbc.sql(MARK_DELIVERY_UNKNOWN).param("id", id).param("claimId", claimId).param("errorCode", errorCode)
            .param("now", toUtc(now)).update() == 1;
    }

    @Override
    public boolean recordLateAcceptance(UUID id, String smtpMessageId, Instant now) {
        return jdbc.sql(RECORD_LATE_ACCEPTANCE).param("id", id).param("messageId", smtpMessageId)
            .param("now", toUtc(now))
            .update() == 1;
    }

    private record Row(ClaimedNotification claimed, Instant nextAttemptAt, Instant createdAt) {}

    private static Row mapRow(ResultSet resultSet, int rowNumber) throws SQLException {
        var claimed = new ClaimedNotification(
            resultSet.getObject("id", UUID.class),
            resultSet.getObject("claim_id", UUID.class),
            NotificationType.valueOf(resultSet.getString("type")),
            NotificationChannel.valueOf(resultSet.getString("channel")),
            resultSet.getInt("attempts"),
            readInstant(resultSet, "locked_until"),
            readInstant(resultSet, "expires_at"),
            NotificationStatus.PROCESSING.name().equals(resultSet.getString("previous_status")));
        return new Row(claimed, readInstant(resultSet, "next_attempt_at"), readInstant(resultSet, "created_at"));
    }

    private static Instant readInstant(ResultSet resultSet, String column) throws SQLException {
        OffsetDateTime value = resultSet.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    /** Same precision as the columns (microseconds) and in UTC. */
    private static OffsetDateTime toUtc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
