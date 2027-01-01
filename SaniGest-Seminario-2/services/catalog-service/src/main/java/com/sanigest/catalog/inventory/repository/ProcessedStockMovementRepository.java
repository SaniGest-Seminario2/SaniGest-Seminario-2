package com.sanigest.catalog.inventory.repository;

import com.sanigest.contract.inventory.event.StockMovementEvent;

import java.time.OffsetDateTime;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Inbox of the stock movements ({@code processed_stock_movements}) and the messages it could not read. */
@Repository
@Transactional(propagation = Propagation.MANDATORY)
public class ProcessedStockMovementRepository {

    private final JdbcClient jdbc;

    public ProcessedStockMovementRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** @return {@code false} if the event was already recorded */
    public boolean register(StockMovementEvent event, OffsetDateTime now) {
        return jdbc.sql("""
                INSERT INTO processed_stock_movements (event_id, company_id, source_type, source_id, direction,
                                                       applied_lines, skipped_lines, clamped_lines, processed_at)
                VALUES (:id, :companyId, :sourceType, :sourceId, :direction, 0, 0, 0, :now)
                ON CONFLICT (event_id) DO NOTHING
                """)
            .param("id", event.eventId())
            .param("companyId", event.companyId())
            .param("sourceType", event.source().type().name())
            .param("sourceId", event.source().documentId())
            .param("direction", event.direction().name())
            .param("now", now)
            .update() == 1;
    }

    public void complete(UUID eventId, int applied, int skipped, int clamped) {
        jdbc.sql("""
                UPDATE processed_stock_movements
                SET applied_lines = :applied, skipped_lines = :skipped, clamped_lines = :clamped
                WHERE event_id = :id
                """)
            .param("applied", applied).param("skipped", skipped).param("clamped", clamped)
            .param("id", eventId)
            .update();
    }

    public boolean contains(UUID eventId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM processed_stock_movements WHERE event_id = :id)")
            .param("id", eventId).query(Boolean.class).single();
    }

    /** Stores the coordinates of an invalid message for review. Repeating it does nothing. */
    public void reject(String topic, int partition, long offset, String eventId, String reason, OffsetDateTime now) {
        jdbc.sql("""
                INSERT INTO rejected_stock_messages (topic, partition_no, kafka_offset, event_id, reason, received_at)
                VALUES (:topic, :partition, :offset, :eventId, :reason, :now)
                ON CONFLICT DO NOTHING
                """)
            .param("topic", topic)
            .param("partition", partition)
            .param("offset", offset)
            .param("eventId", eventId == null || eventId.length() > 100 ? null : eventId)
            .param("reason", reason.length() > 200 ? reason.substring(0, 200) : reason)
            .param("now", now)
            .update();
    }
}
