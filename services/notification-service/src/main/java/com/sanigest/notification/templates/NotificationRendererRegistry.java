package com.sanigest.notification.templates;

import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationType;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.stereotype.Component;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;
import com.sanigest.notification.enums.RenderingFailure;
import com.sanigest.notification.exceptions.NotificationRenderingException;

/**
 * Selecciona el {@link NotificationRenderer} por tipo y canal. Los renderers son beans explícitos (sin plugins ni
 * reflexión); dos para el mismo par impiden arrancar.
 */
@Component
public class NotificationRendererRegistry {

    private record Key(NotificationType type, NotificationChannel channel) {}

    private final Map<Key, NotificationRenderer> renderers;

    public NotificationRendererRegistry(List<NotificationRenderer> renderers) {
        var map = new HashMap<Key, NotificationRenderer>();
        for (NotificationRenderer r : renderers) {
            var key = new Key(Objects.requireNonNull(r.supportedType(), "supportedType"),
                Objects.requireNonNull(r.supportedChannel(), "supportedChannel"));
            if (map.putIfAbsent(key, r) != null) {
                throw new IllegalStateException("Hay más de un NotificationRenderer para " + key.type() + "/" + key.channel());
            }
        }
        this.renderers = Map.copyOf(map);
    }

    /**
     * @throws NotificationRenderingException UNSUPPORTED_NOTIFICATION_TYPE si no hay renderer para el tipo, o
     *                                        UNSUPPORTED_NOTIFICATION_CHANNEL si lo hay para otro canal
     */
    public RenderedEmail render(NotificationDeliveryData notification, UUID claimId) {
        Objects.requireNonNull(notification, "notification");
        NotificationRenderer renderer = renderers.get(new Key(notification.type(), notification.channel()));
        if (renderer == null) {
            boolean typeKnown = renderers.keySet().stream().anyMatch(k -> k.type() == notification.type());
            throw new NotificationRenderingException(typeKnown
                ? RenderingFailure.UNSUPPORTED_NOTIFICATION_CHANNEL : RenderingFailure.UNSUPPORTED_NOTIFICATION_TYPE);
        }
        return renderer.render(notification, claimId);
    }
}
