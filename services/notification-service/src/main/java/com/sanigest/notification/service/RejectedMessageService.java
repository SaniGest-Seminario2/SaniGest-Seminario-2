package com.sanigest.notification.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.entity.RejectedKafkaMessage;
import com.sanigest.notification.repository.RejectedKafkaMessageRepository;

/**
 * Registra en cuarentena, en su propia transacción, un registro no identificable o que falló de forma
 * permanente. Si PostgreSQL no está disponible, la excepción se propaga y el offset no se confirma.
 */
@Service
public class RejectedMessageService {

    private final RejectedKafkaMessageRepository repository;
    private final Clock clock;

    public RejectedMessageService(RejectedKafkaMessageRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** @return {@code true} si se creó la fila; {@code false} si este registro ya estaba en cuarentena */
    @Transactional
    public boolean quarantine(KafkaRecordMetadata metadata, String errorCode, UUID eventId, String fingerprint) {
        return repository.insertIfAbsent(RejectedKafkaMessage.of(metadata, errorCode, eventId, fingerprint, clock.instant()));
    }
}
