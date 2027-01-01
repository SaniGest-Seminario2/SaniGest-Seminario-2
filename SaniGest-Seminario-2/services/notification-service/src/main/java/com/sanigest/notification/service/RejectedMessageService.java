package com.sanigest.notification.service;

import java.time.Clock;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.sanigest.notification.dtos.KafkaRecordMetadata;
import com.sanigest.notification.entity.RejectedKafkaMessage;
import com.sanigest.notification.repository.RejectedKafkaMessageRepository;

/**
 * Records in quarantine, in its own transaction, a record that is not identifiable or that failed
 * permanently. If PostgreSQL is not available, the exception is propagated and the offset is not
 * committed.
 */
@Service
public class RejectedMessageService {

    private final RejectedKafkaMessageRepository repository;
    private final Clock clock;

    public RejectedMessageService(RejectedKafkaMessageRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    /** @return {@code true} if the row was created; {@code false} if this record was already in quarantine */
    @Transactional
    public boolean quarantineMessage(KafkaRecordMetadata metadata, String errorCode, UUID eventId, String fingerprint) {
        return repository.insertIfAbsent(RejectedKafkaMessage.of(metadata, errorCode, eventId, fingerprint, clock.instant()));
    }
}
