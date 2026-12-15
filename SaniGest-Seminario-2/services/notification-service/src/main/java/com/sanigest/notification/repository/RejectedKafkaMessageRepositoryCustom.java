package com.sanigest.notification.repository;

import com.sanigest.notification.entity.RejectedKafkaMessage;

/** Inserción idempotente de la cuarentena. Requiere una transacción activa. */
public interface RejectedKafkaMessageRepositoryCustom {

    /**
     * {@code INSERT … ON CONFLICT (consumer_name, topic, partition_number, kafka_offset) DO NOTHING}: la
     * reentrega del mismo registro no crea otra fila.
     *
     * @return {@code true} si se insertó
     */
    boolean insertIfAbsent(RejectedKafkaMessage message);
}
