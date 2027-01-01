package com.sanigest.notification.utils.registry;

import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.failure.RenderingFailure;
import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.notification.enums.type.NotificationType;
import com.sanigest.notification.exceptions.NotificationRenderingException;
import com.sanigest.notification.templates.renderer.NotificationRenderer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Selects the {@link NotificationRenderer} by type and channel. The renderers are explicit beans (without plugins
 * or reflection); two for the same pair prevent startup.
 */
@Component
public class NotificationRendererRegistry {

    private record Key(NotificationType type, NotificationChannel channel) {}

    private final Map<Key, NotificationRenderer> renderers;

    public NotificationRendererRegistry(List<NotificationRenderer> renderers) {
        var map = new HashMap<Key, NotificationRenderer>();
        for (NotificationRenderer notificationRenderer : renderers) {
            var key = new Key(Objects.requireNonNull(notificationRenderer.supportedType(), "supportedType"),
                Objects.requireNonNull(notificationRenderer.supportedChannel(), "supportedChannel"));
            if (map.putIfAbsent(key, notificationRenderer) != null) {
                throw new IllegalStateException("There is more than one NotificationRenderer for " + key.type() + "/" + key.channel());
            }
        }
        this.renderers = Map.copyOf(map);
    }

    /**
     * @throws NotificationRenderingException UNSUPPORTED_NOTIFICATION_TYPE if there is no renderer for the
     * type, or UNSUPPORTED_NOTIFICATION_CHANNEL if there is one for another channel
     */
    public RenderedEmail render(NotificationDeliveryData notification, UUID claimId) {
        Objects.requireNonNull(notification, "notification");
        NotificationRenderer renderer = renderers.get(new Key(notification.type(), notification.channel()));
        if (renderer == null) {
            boolean typeKnown = renderers.keySet().stream().anyMatch(key -> key.type() == notification.type());
            throw new NotificationRenderingException(typeKnown
                ? RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL : RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        return renderer.render(notification, claimId);
    }
}
