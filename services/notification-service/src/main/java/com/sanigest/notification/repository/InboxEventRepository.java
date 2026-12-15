package com.sanigest.notification.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import com.sanigest.notification.entity.InboxEvent;

/** Inbox de eventos consumidos. Sin consultas ilimitadas: solo búsqueda por la clave lógica. */
public interface InboxEventRepository extends JpaRepository<InboxEvent, UUID>, InboxEventRepositoryCustom {

    Optional<InboxEvent> findByConsumerNameAndEventId(String consumerName, UUID eventId);
}
