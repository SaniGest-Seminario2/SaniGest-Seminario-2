package com.sanigest.notification.templates.renderer;

import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.utils.registry.NotificationRendererRegistry;

import java.util.UUID;

/**
 * Prepares the content of a notification type for a channel. Without side effects: it does not send, change statuses,
 * increment attempts, publish events or persist the result. Each type/channel pair has at most one renderer
 * ({@link NotificationRendererRegistry} checks it on startup).
 */
public interface NotificationRenderer {

    NotificationType supportedType();

    NotificationChannel supportedChannel();

    /**
     * @param notification data loaded by {@link NotificationDeliveryDataLoader}
     * @param claimId      {@code null} for a PENDING notification; the lease's {@code claimId} for PROCESSING
     * @throws NotificationRenderingException with a controlled {@link RenderingFailure}
     */
    RenderedEmail render(NotificationDeliveryData notification, UUID claimId);
}
