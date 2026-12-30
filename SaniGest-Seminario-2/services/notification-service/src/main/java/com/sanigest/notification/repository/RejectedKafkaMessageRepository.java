package com.sanigest.notification.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import com.sanigest.notification.entity.RejectedKafkaMessage;

/** Quarantine of Kafka records. Without endpoints or replay at this stage. */
public interface RejectedKafkaMessageRepository
    extends JpaRepository<RejectedKafkaMessage, UUID>, RejectedKafkaMessageRepositoryCustom {

    List<RejectedKafkaMessage> findByEventIdOrderByRejectedAtAsc(UUID eventId, Pageable pageable);
}
