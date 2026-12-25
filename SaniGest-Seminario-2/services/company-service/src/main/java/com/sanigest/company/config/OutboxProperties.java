package com.sanigest.company.config;

import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Configuración del outbox ({@code company.outbox.*}). El topic es el nombre físico en Kafka; es distinto
 * del tipo lógico del evento ({@code company.invitation.created.v1}).
 */
@ConfigurationProperties("company.outbox")
public record OutboxProperties(@DefaultValue Topics topics) {

    private static final Pattern TOPIC_NAME = Pattern.compile("[A-Za-z0-9._-]{1,249}");

    /**
     * @param invitationDelivery topic de entrega de invitaciones; transporta material secreto cifrado, por lo
     *                           que su acceso debe restringirse al consumidor autorizado
     * @param subscriptionNotifications topic de los correos sobre la suscripción
     */
    public record Topics(@DefaultValue("company.invitation.delivery.v1") String invitationDelivery,
                         @DefaultValue("company.subscription-notifications.v1") String subscriptionNotifications) {
        public Topics {
            requireTopic(invitationDelivery, "invitation-delivery");
            requireTopic(subscriptionNotifications, "subscription-notifications");
        }

        private static void requireTopic(String topic, String property) {
            if (topic == null || !TOPIC_NAME.matcher(topic).matches()) {
                throw new IllegalArgumentException("company.outbox.topics." + property + " no es un nombre de topic válido");
            }
        }
    }
}
