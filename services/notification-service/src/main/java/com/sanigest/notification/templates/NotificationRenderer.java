package com.sanigest.notification.templates;

import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.notification.enums.NotificationType;

import java.util.UUID;
import com.sanigest.notification.dtos.NotificationDeliveryData;
import com.sanigest.notification.dtos.RenderedEmail;

/**
 * Prepara el contenido de un tipo de notificación para un canal. Sin efectos secundarios: no envía, no cambia estados,
 * no incrementa intentos, no publica eventos y no persiste el resultado. Cada par tipo/canal tiene a lo sumo un
 * renderer ({@link NotificationRendererRegistry} lo comprueba al arrancar).
 */
public interface NotificationRenderer {

    NotificationType supportedType();

    NotificationChannel supportedChannel();

    /**
     * @param notification datos cargados por {@link NotificationDeliveryDataLoader}
     * @param claimId      {@code null} para una notificación PENDING; el {@code claimId} del lease para PROCESSING
     * @throws NotificationRenderingException con un {@link RenderingFailure} controlado
     */
    RenderedEmail render(NotificationDeliveryData notification, UUID claimId);
}
