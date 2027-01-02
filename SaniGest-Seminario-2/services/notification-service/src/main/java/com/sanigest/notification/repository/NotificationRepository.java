package com.sanigest.notification.repository;

import com.sanigest.notification.entity.Notification;
import com.sanigest.notification.enums.status.NotificationStatus;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.repository.custom.NotificationRepositoryCustom;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * Persistence of {@link Notification}. The queries by status are always paginated.
 * <p>
 * An event can cause several deliveries (different types, channels or recipients), so the lookup by
 * {@code sourceEventId} returns a list; the specific delivery is unique by
 * {@code (sourceEventId, type, channel, recipient)}.
 * <p>
 * The Delivery Worker's operations (claiming, lease recovery and transitions with a fencing token) are in
 * {@link NotificationRepositoryCustom}.
 */
public interface NotificationRepository extends JpaRepository<Notification, UUID>, NotificationRepositoryCustom {

    /** Deliveries derived from an event. Small cardinality, bounded by the delivery's uniqueness. */
    List<Notification> findBySourceEventIdOrderByCreatedAtAscIdAsc(UUID sourceEventId);

    /** The delivery identified by the unique constraint. {@code recipient} must be normalized. */
    Optional<Notification> findBySourceEventIdAndTypeAndChannelAndRecipient(
        UUID sourceEventId, NotificationType type, NotificationChannel channel, String recipient);

    Page<Notification> findByStatus(NotificationStatus status, Pageable pageable);

    /**
     * Notifications in {@code status} with {@code nextAttemptAt <= now}, in the order of the
     * {@code idx_notifications_pending} index. Read-only and diagnosis: the Delivery Worker claims
     * with {@link NotificationRepositoryCustom#claim}.
     */
    List<Notification> findByStatusAndNextAttemptAtLessThanEqualOrderByNextAttemptAtAscCreatedAtAscIdAsc(
        NotificationStatus status, Instant now, Pageable pageable);
}
