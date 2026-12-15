package com.sanigest.notification.repository;

import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationStatus;
import com.sanigest.notification.enums.NotificationType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistencia de {@link Notification}. Las consultas por estado son siempre paginadas.
 * <p>
 * Un evento puede originar varias entregas (distintos tipos, canales o destinatarios), por eso la búsqueda
 * por {@code sourceEventId} devuelve una lista; la entrega concreta es única por
 * {@code (sourceEventId, type, channel, recipient)}.
 * <p>
 * Las operaciones del Delivery Worker (reclamación, recuperación de leases y transiciones con fencing token) están en
 * {@link NotificationRepositoryCustom}.
 */
public interface NotificationRepository extends JpaRepository<Notification, UUID>, NotificationRepositoryCustom {

    /** Entregas derivadas de un evento. Cardinalidad pequeña y acotada por la unicidad de la entrega. */
    List<Notification> findBySourceEventIdOrderByCreatedAtAscIdAsc(UUID sourceEventId);

    /** La entrega identificada por la restricción única. {@code recipient} debe estar normalizado. */
    Optional<Notification> findBySourceEventIdAndTypeAndChannelAndRecipient(
        UUID sourceEventId, NotificationType type, NotificationChannel channel, String recipient);

    Page<Notification> findByStatus(NotificationStatus status, Pageable pageable);

    /**
     * Notificaciones en {@code status} con {@code nextAttemptAt <= now}, en el orden del índice
     * {@code idx_notifications_pending}. Solo lectura y diagnóstico: el Delivery Worker reclama con
     * {@link NotificationRepositoryCustom#claim}.
     */
    List<Notification> findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
        NotificationStatus status, Instant now, Pageable pageable);
}
