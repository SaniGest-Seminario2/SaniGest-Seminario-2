package com.sanigest.notification.repository.custom;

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
    public boolean insertIfAbsent(InboxEvent inboxEvent) {
        return jdbc.sql(INSERT)
            .param("id", inboxEvent.getId())
            .param("consumerName", inboxEvent.getConsumerName())
            .param("eventId", inboxEvent.getEventId())
            .param("eventType", inboxEvent.getEventType())
            .param("eventVersion", inboxEvent.getEventVersion())
            .param("sourceService", inboxEvent.getSourceService())
            .param("aggregateType", inboxEvent.getAggregateType())
            .param("aggregateId", inboxEvent.getAggregateId())
            .param("topic", inboxEvent.getTopic())
            .param("partition", inboxEvent.getPartitionNumber())
            .param("offset", inboxEvent.getKafkaOffset())
            .param("fingerprint", inboxEvent.getPayloadFingerprint())
            .param("status", inboxEvent.getStatus().name())
            .param("occurredAt", toUtc(inboxEvent.getOccurredAt()))
            .param("receivedAt", toUtc(inboxEvent.getReceivedAt()))
            .param("errorCode", inboxEvent.getLastErrorCode())
            .param("now", toUtc(inboxEvent.getCreatedAt()))
            .update() == 1;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean markProcessed(UUID id, Instant now) {
        return jdbc.sql(MARK_PROCESSED).param("id", id).param("now", toUtc(now)).update() == 1;
    }

    static OffsetDateTime toUtc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
