package com.sanigest.notification.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Obsolescence of the invitation emails (close and supersession), only on Notification DB.
 *
 * <p>The cancellation reaches the PENDING notifications and the PROCESSING ones whose SMTP has not started yet
 * ({@code delivery_started_at IS NULL}). If it coincides with the worker's {@code markDeliveryStarted}, PostgreSQL
 * serializes both updates on the row and re-evaluates the condition, so only one of the two wins:
 * <ul>
 *   <li>The cancellation wins: the worker's delivery start no longer finds the claim valid and it is not sent.</li>
 *   <li>The worker wins: the email is already in progress and, since an SMTP send cannot be undone, its
 *       result is kept.</li>
 * </ul>
 */
@Repository
public class InvitationObsolescenceRepository {

    public static final String CLOSED = "INVITATION_CLOSED";
    public static final String SUPERSEDED = "INVITATION_SUPERSEDED";

    private static final String CANCEL = """
        UPDATE notifications
        SET status = 'CANCELLED', last_error_code = :code, locked_by = NULL, locked_until = NULL, claim_id = NULL,
            updated_at = GREATEST(:now, created_at), version = version + 1
        WHERE type = 'COMPANY_INVITATION' AND reference_id = :referenceId
          AND (status = 'PENDING' OR (status = 'PROCESSING' AND delivery_started_at IS NULL))
        """;

    private final JdbcClient jdbc;

    public InvitationObsolescenceRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Serializes, until the end of the transaction, the processing of events of the same invitation. Kafka already
     * orders them by partition, but two consumers may overlap during a rebalance.
     */
    public void lock(UUID invitationId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "invitation:" + invitationId)
            .query((resultSet, rowNumber) -> 1).list();
    }

    /** @return {@code true} if this event recorded the close; {@code false} if it was already recorded */
    public boolean recordClosure(UUID invitationId, long companyId, String reason, Instant closedAt, UUID sourceEventId,
                                 Instant now) {
        return jdbc.sql("""
                INSERT INTO invitation_closures (invitation_id, company_id, reason, closed_at, source_event_id, recorded_at)
                VALUES (:invitationId, :companyId, :reason, :closedAt, :sourceEventId, :now)
                ON CONFLICT (invitation_id) DO NOTHING
                """)
            .param("invitationId", invitationId)
            .param("companyId", companyId)
            .param("reason", reason)
            .param("closedAt", toUtc(closedAt))
            .param("sourceEventId", sourceEventId)
            .param("now", toUtc(now))
            .update() == 1;
    }

    public boolean isClosed(UUID invitationId) {
        return jdbc.sql("SELECT 1 FROM invitation_closures WHERE invitation_id = :id")
            .param("id", invitationId).query((resultSet, rowNumber) -> 1).optional().isPresent();
    }

    /** Most recent validity already recorded for the invitation (any status), if there is one. */
    public Optional<Instant> latestExpiration(UUID invitationId) {
        return jdbc.sql("""
                SELECT max(expires_at) FROM notifications
                WHERE type = 'COMPANY_INVITATION' AND reference_id = :referenceId
                """)
            .param("referenceId", invitationId.toString())
            .query((resultSet, rowNumber) -> resultSet.getObject(1, OffsetDateTime.class))
            .list().stream()
            .filter(Objects::nonNull)
            .map(OffsetDateTime::toInstant)
            .findFirst();
    }

    /** Cancels all the invitation's emails not started yet. */
    public int cancelAll(UUID invitationId, String code, Instant now) {
        return jdbc.sql(CANCEL)
            .param("referenceId", invitationId.toString())
            .param("code", code)
            .param("now", toUtc(now))
            .update();
    }

    /** Cancels the emails not started yet of validities earlier than {@code expiresAt} (superseded resends). */
    public int cancelOlderThan(UUID invitationId, Instant expiresAt, Instant now) {
        return jdbc.sql(CANCEL + " AND expires_at < :expiresAt")
            .param("referenceId", invitationId.toString())
            .param("code", SUPERSEDED)
            .param("expiresAt", toUtc(expiresAt))
            .param("now", toUtc(now))
            .update();
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
