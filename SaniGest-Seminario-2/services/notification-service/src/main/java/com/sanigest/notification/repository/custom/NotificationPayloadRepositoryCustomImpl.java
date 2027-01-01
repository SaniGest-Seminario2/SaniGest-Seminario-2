package com.sanigest.notification.repository.custom;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** JDBC implementation of {@link NotificationPayloadRepositoryCustom}; it shares the active JPA transaction. */
@Transactional(propagation = Propagation.MANDATORY)
public class NotificationPayloadRepositoryCustomImpl implements NotificationPayloadRepositoryCustom {

    private static final String CLEAR = """
        UPDATE notification_payloads
        SET protected_data = NULL, updated_at = GREATEST(:now, created_at), version = version + 1
        WHERE notification_id = :id AND protected_data IS NOT NULL
        """;

    private static final String CLEAR_MANY = """
        UPDATE notification_payloads
        SET protected_data = NULL, updated_at = GREATEST(:now, created_at), version = version + 1
        WHERE notification_id IN (:ids) AND protected_data IS NOT NULL
        """;

    private static final String CLEAR_RETIRED = """
        WITH retired AS (
            SELECT p.notification_id
            FROM notification_payloads p
            JOIN notifications n ON n.id = p.notification_id
            WHERE p.protected_data IS NOT NULL
              AND (n.status IN ('SENT', 'EXPIRED', 'CANCELLED')
                OR (n.expires_at IS NOT NULL AND n.expires_at <= :now
                    AND (n.status <> 'PROCESSING' OR n.locked_until <= :now))
                OR (n.expires_at IS NULL AND n.status IN ('FAILED', 'DELIVERY_UNKNOWN')))
            ORDER BY p.notification_id
            LIMIT :limit
            FOR UPDATE OF p SKIP LOCKED
        )
        UPDATE notification_payloads p
        SET protected_data = NULL, updated_at = GREATEST(:now, p.created_at), version = p.version + 1
        FROM retired r
        WHERE p.notification_id = r.notification_id
        """;

    private final JdbcClient jdbc;

    public NotificationPayloadRepositoryCustomImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public boolean clearProtectedData(UUID notificationId, Instant now) {
        return jdbc.sql(CLEAR).param("id", notificationId).param("now", toUtc(now)).update() == 1;
    }

    @Override
    public int clearProtectedDataOf(Collection<UUID> notificationIds, Instant now) {
        if (notificationIds.isEmpty()) {
            return 0;
        }
        return jdbc.sql(CLEAR_MANY).param("ids", List.copyOf(notificationIds)).param("now", toUtc(now)).update();
    }

    @Override
    public int clearRetiredProtectedData(Instant now, int limit) {
        if (limit <= 0) {
            return 0;
        }
        return jdbc.sql(CLEAR_RETIRED).param("now", toUtc(now)).param("limit", limit).update();
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
