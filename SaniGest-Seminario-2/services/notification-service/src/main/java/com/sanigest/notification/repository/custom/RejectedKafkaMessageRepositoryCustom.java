package com.sanigest.notification.repository.custom;

import com.sanigest.notification.entity.RejectedKafkaMessage;

/** Idempotent insertion of the quarantine. It requires an active transaction. */
public interface RejectedKafkaMessageRepositoryCustom {

    /**
     * {@code INSERT … ON CONFLICT (consumer_name, topic, partition_number, kafka_offset) DO NOTHING}:
     * the redelivery of the same record does not create another row.
     *
     * @return {@code true} if it was inserted
     */
    boolean insertIfAbsent(RejectedKafkaMessage message);
}
