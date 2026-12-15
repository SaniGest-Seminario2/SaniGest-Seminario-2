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
 * Obsolescencia de los correos de invitación (cierre y supersesión), solo sobre Notification DB.
 *
 * <p>La cancelación alcanza las notificaciones PENDING y las PROCESSING cuyo SMTP aún no empezó
 * ({@code delivery_started_at IS NULL}). Si coincide con el {@code markDeliveryStarted} del worker, PostgreSQL serializa
 * ambas actualizaciones sobre la fila y reevalúa la condición, así que gana solo una de las dos:
 * <ul>
 *   <li>Gana la cancelación: el inicio de entrega del worker ya no encuentra la reclamación vigente y no se envía.</li>
 *   <li>Gana el worker: el correo ya está en curso y, como un envío SMTP no se puede deshacer, se conserva su
 *       resultado.</li>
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
     * Serializa, hasta el fin de la transacción, el procesamiento de eventos de una misma invitación. Kafka ya los
     * ordena por partición, pero dos consumidores pueden solaparse durante un rebalanceo.
     */
    public void lock(UUID invitationId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(:key, 0))")
            .param("key", "invitation:" + invitationId)
            .query((rs, n) -> 1).list();
    }

    /** @return {@code true} si este evento registró el cierre; {@code false} si ya estaba registrado */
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
            .param("closedAt", ts(closedAt))
            .param("sourceEventId", sourceEventId)
            .param("now", ts(now))
            .update() == 1;
    }

    public boolean isClosed(UUID invitationId) {
        return jdbc.sql("SELECT 1 FROM invitation_closures WHERE invitation_id = :id")
            .param("id", invitationId).query((rs, n) -> 1).optional().isPresent();
    }

    /** Vigencia más reciente ya registrada para la invitación (cualquier estado), si hay alguna. */
    public Optional<Instant> latestExpiration(UUID invitationId) {
        return jdbc.sql("""
                SELECT max(expires_at) FROM notifications
                WHERE type = 'COMPANY_INVITATION' AND reference_id = :referenceId
                """)
            .param("referenceId", invitationId.toString())
            .query((rs, n) -> rs.getObject(1, OffsetDateTime.class))
            .list().stream()
            .filter(Objects::nonNull)
            .map(OffsetDateTime::toInstant)
            .findFirst();
    }

    /** Cancela todos los correos aún no iniciados de la invitación. */
    public int cancelAll(UUID invitationId, String code, Instant now) {
        return jdbc.sql(CANCEL)
            .param("referenceId", invitationId.toString())
            .param("code", code)
            .param("now", ts(now))
            .update();
    }

    /** Cancela los correos aún no iniciados de vigencias anteriores a {@code expiresAt} (reenvíos superados). */
    public int cancelOlderThan(UUID invitationId, Instant expiresAt, Instant now) {
        return jdbc.sql(CANCEL + " AND expires_at < :expiresAt")
            .param("referenceId", invitationId.toString())
            .param("code", SUPERSEDED)
            .param("expiresAt", ts(expiresAt))
            .param("now", ts(now))
            .update();
    }

    private static OffsetDateTime ts(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
