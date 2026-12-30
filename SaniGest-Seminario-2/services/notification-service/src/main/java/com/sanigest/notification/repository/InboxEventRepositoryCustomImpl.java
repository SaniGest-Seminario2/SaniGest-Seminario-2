package com.sanigest.notification.repository;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.entity.InboxEvent;

/** JDBC implementation of the {@link InboxEventRepositoryCustom} fragment. It shares the JPA transaction's connection. */
public class InboxEventRepositoryCustomImpl implements InboxEventRepositoryCustom {

    private static final String INSERT = """
        INSERT INTO inbox_events (id, consumer_name, event_id, event_type, event_version, source_service,
            aggregate_type, aggregate_id, topic, partition_number, kafka_offset, payload_fingerprint, status,
            occurred_at, received_at, processed_at, last_error_code, created_at, updated_at, version)
        VALUES (:id, :consumerName, :eventId, :eventType, :eventVersion, :sourceService, :aggregateType,
            :aggregateId, :topic, :partition, :offset, :fingerprint, :status, :occurredAt, :receivedAt, NULL,
            :errorCode, :now, :now, 0)
        ON CONFLICT (consumer_name, event_id) DO NOTHING
        """;

    private static final String MARK_PROCESSED = """
        UPDATE inbox_events
           SET status = 'PROCESSED', processed_at = :now, updated_at = :now, version = version + 1
         WHERE id = :id AND status = 'RECEIVED'
        """;

    private final JdbcClient jdbc;

    public InboxEventRepositoryCustomImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean insertIfAbsent(InboxEvent e) {
        return jdbc.sql(INSERT)
            .param("id", e.getId())
            .param("consumerName", e.getConsumerName())
            .param("eventId", e.getEventId())
            .param("eventType", e.getEventType())
            .param("eventVersion", e.getEventVersion())
            .param("sourceService", e.getSourceService())
            .param("aggregateType", e.getAggregateType())
            .param("aggregateId", e.getAggregateId())
            .param("topic", e.getTopic())
            .param("partition", e.getPartitionNumber())
            .param("offset", e.getKafkaOffset())
            .param("fingerprint", e.getPayloadFingerprint())
            .param("status", e.getStatus().name())
            .param("occurredAt", ts(e.getOccurredAt()))
            .param("receivedAt", ts(e.getReceivedAt()))
            .param("errorCode", e.getLastErrorCode())
            .param("now", ts(e.getCreatedAt()))
            .update() == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID id, Instant now) {
        return jdbc.sql(MARK_PROCESSED).param("id", id).param("now", ts(now)).update() == 1;
    }

    static OffsetDateTime ts(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
