package com.sanigest.company.config;

import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox configuration ({@code company.outbox.*}). The topic is the physical name in Kafka; it is
 * different from the event's logical type ({@code company.invitation.created.v1}).
 */
@ConfigurationProperties("company.outbox")
public record OutboxProperties(@DefaultValue Topics topics) {

    private static final Pattern TOPIC_NAME = Pattern.compile("[A-Za-z0-9._-]{1,249}");

    /**
     * @param invitationDelivery invitation delivery topic; it carries encrypted secret material, so access to
     * it must be restricted to the authorized consumer
     * @param subscriptionNotifications topic of the emails about the subscription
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
