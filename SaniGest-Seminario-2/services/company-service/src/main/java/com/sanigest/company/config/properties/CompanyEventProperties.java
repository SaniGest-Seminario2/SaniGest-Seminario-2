package com.sanigest.company.config.properties;

import java.util.regex.Pattern;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Kafka topics of this service's events ({@code company.events.*}): physical names, different from the event's logical
 * type ({@code company.invitation.created.v1}). libraries/outbox publishes them ({@code sanigest.outbox.*}).
 *
 * @param invitationDeliveryTopic        invitation delivery; it carries encrypted secret material, so access to it must be
 *                                       restricted to the authorized consumer
 * @param subscriptionNotificationsTopic emails about the subscription
 */
@ConfigurationProperties("company.events")
public record CompanyEventProperties(
    @DefaultValue("company.invitation.delivery.v1") String invitationDeliveryTopic,
    @DefaultValue("company.subscription-notifications.v1") String subscriptionNotificationsTopic
) {

    private static final Pattern TOPIC_NAME = Pattern.compile("[A-Za-z0-9._-]{1,249}");

    public CompanyEventProperties {
        requireTopic(invitationDeliveryTopic, "invitation-delivery-topic");
        requireTopic(subscriptionNotificationsTopic, "subscription-notifications-topic");
    }

    private static void requireTopic(String topic, String property) {
        if (topic == null || !TOPIC_NAME.matcher(topic).matches()) {
            throw new IllegalArgumentException("company.events." + property + " is not a valid topic name");
        }
    }
}
