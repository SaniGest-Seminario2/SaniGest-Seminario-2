package com.sanigest.notification.repository.custom;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.entity.RejectedKafkaMessage;

public class RejectedKafkaMessageRepositoryCustomImpl implements RejectedKafkaMessageRepositoryCustom {

    private static final String INSERT = """
        INSERT INTO rejected_kafka_messages (id, consumer_name, topic, partition_number, kafka_offset, event_id,
            error_code, payload_fingerprint, raw_payload_sha256, payload_bytes, record_timestamp, received_at,
            rejected_at)
        VALUES (:id, :consumerName, :topic, :partition, :offset, :eventId, :errorCode, :fingerprint, :rawSha256,
            :payloadBytes, :recordTimestamp, :receivedAt, :rejectedAt)
        ON CONFLICT (consumer_name, topic, partition_number, kafka_offset) DO NOTHING
        """;

    private final JdbcClient jdbc;

    public RejectedKafkaMessageRepositoryCustomImpl(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean insertIfAbsent(RejectedKafkaMessage rejectedKafkaMessage) {
        return jdbc.sql(INSERT)
            .param("id", rejectedKafkaMessage.getId())
            .param("consumerName", rejectedKafkaMessage.getConsumerName())
            .param("topic", rejectedKafkaMessage.getTopic())
            .param("partition", rejectedKafkaMessage.getPartitionNumber())
            .param("offset", rejectedKafkaMessage.getKafkaOffset())
            .param("eventId", rejectedKafkaMessage.getEventId())
            .param("errorCode", rejectedKafkaMessage.getErrorCode())
            .param("fingerprint", rejectedKafkaMessage.getPayloadFingerprint())
            .param("rawSha256", rejectedKafkaMessage.getRawPayloadSha256())
            .param("payloadBytes", rejectedKafkaMessage.getPayloadBytes())
            .param("recordTimestamp", toUtc(rejectedKafkaMessage.getRecordTimestamp()))
            .param("receivedAt", toUtc(rejectedKafkaMessage.getReceivedAt()))
            .param("rejectedAt", toUtc(rejectedKafkaMessage.getRejectedAt()))
            .update() == 1;
    }

    private static OffsetDateTime toUtc(Instant instant) {
        return instant.truncatedTo(ChronoUnit.MICROS).atOffset(ZoneOffset.UTC);
    }
}
