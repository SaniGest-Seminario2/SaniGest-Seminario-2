package com.sanigest.notification.repository;

import com.sanigest.notification.entity.NotificationPayload;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Datos de entrega por {@code notificationId}. Solo para uso interno (consumidor y Delivery Worker); nunca se
 * expone ni se devuelve en DTOs. La eliminación controlada del material cifrado la hacen las operaciones de
 * {@link NotificationPayloadRepositoryCustom} (SQL condicional, sin cargar la entidad).
 */
public interface NotificationPayloadRepository extends JpaRepository<NotificationPayload, UUID>,
    NotificationPayloadRepositoryCustom {
}
