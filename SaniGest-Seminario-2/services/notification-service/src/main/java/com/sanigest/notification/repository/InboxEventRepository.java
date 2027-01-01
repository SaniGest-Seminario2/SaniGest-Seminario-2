package com.sanigest.notification.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import com.sanigest.notification.entity.InboxEvent;
import com.sanigest.notification.repository.custom.InboxEventRepositoryCustom;

/** Inbox of consumed events. Without unbounded queries: only lookup by the logical key. */
public interface InboxEventRepository extends JpaRepository<InboxEvent, UUID>, InboxEventRepositoryCustom {

    Optional<InboxEvent> findByConsumerNameAndEventId(String consumerName, UUID eventId);
}
