package com.sanigest.notification.repository;

import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.repository.custom.NotificationPayloadRepositoryCustom;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Delivery data by {@code notificationId}. Only for internal use (consumer and Delivery Worker); it is never
 * exposed or returned in DTOs. The controlled deletion of the encrypted material is done by the operations of
 * {@link NotificationPayloadRepositoryCustom} (conditional SQL, without loading the entity).
 */
public interface NotificationPayloadRepository extends JpaRepository<NotificationPayload, UUID>,
    NotificationPayloadRepositoryCustom {
}
