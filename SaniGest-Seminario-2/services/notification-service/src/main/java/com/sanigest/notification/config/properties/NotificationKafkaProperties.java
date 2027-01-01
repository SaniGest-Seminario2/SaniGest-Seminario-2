package com.sanigest.notification.config.properties;

import com.sanigest.messaging.kafka.contract.ConsumerOptions;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Notification Service's Kafka consumer ({@code notification.kafka.*}). It is validated on startup; the error
 * messages name the property, never its value.
 *
 * @param bootstrapServers brokers (in Docker, {@code kafka:19092})
 * @param clientId         the consumer's {@code client.id}
 * @param consumer         group, topic, polling and timeouts
 * @param retry            backoff of the records that fail
 * @param properties additional Kafka properties (TLS/SASL in production, with secret values only through the
 *                         environment). They cannot override the ones the service sets.
 */
@ConfigurationProperties("notification.kafka")
public record NotificationKafkaProperties(
    @DefaultValue("localhost:9092") String bootstrapServers,
    @DefaultValue("notification-service") String clientId,
    @DefaultValue Consumer consumer,
    @DefaultValue Retry retry,
    Map<String, String> properties
) {

    /** Properties controlled by the service or the library: they are not accepted in {@code properties}. */
    static final Set<String> PROTECTED_KEYS = Set.of("bootstrap.servers", "group.id", "client.id",
        "enable.auto.commit", "auto.offset.reset", "max.poll.records", "max.poll.interval.ms", "session.timeout.ms",
        "default.api.timeout.ms", "allow.auto.create.topics", "key.deserializer", "value.deserializer");

    /**
     * @param enabled           whether the consumer starts (it can be turned off for isolated tests)
     * @param groupId           consumer group exclusive to Notification Service
     * @param invitationTopic   invitation delivery topic
     * @param invoiceTopic      topic of issued invoices sent by email
     * @param subscriptionTopic topic of notices about the subscription
     * @param reminderTopic     payment reminder topic
     * @param autoOffsetReset {@code earliest} (new group: it processes what is retained) or {@code latest}; it does
     * not affect a
     *                          group with committed offsets
     * @param maxPollRecords    records per poll
     * @param maxMessageBytes   maximum accepted size of a message (UTF-8)
     */
    public record Consumer(
        @DefaultValue("true") boolean enabled,
        @DefaultValue("sanigest-notification-service-v1") String groupId,
        @DefaultValue("company.invitation.delivery.v1") String invitationTopic,
        @DefaultValue("billing.invoice-notifications.v1") String invoiceTopic,
        @DefaultValue("company.subscription-notifications.v1") String subscriptionTopic,
        @DefaultValue("billing.collection-reminders.v1") String reminderTopic,
        @DefaultValue("earliest") String autoOffsetReset,
        @DefaultValue("20") int maxPollRecords,
        @DefaultValue("500ms") Duration pollTimeout,
        @DefaultValue("5m") Duration maxPollInterval,
        @DefaultValue("45s") Duration sessionTimeout,
        @DefaultValue("15s") Duration defaultApiTimeout,
        @DefaultValue("15s") Duration closeTimeout,
        @DefaultValue("16384") int maxMessageBytes
    ) {
        public Consumer {
            requireText(groupId, "notification.kafka.consumer.group-id");
            requireText(invitationTopic, "notification.kafka.consumer.invitation-topic");
            requireText(invoiceTopic, "notification.kafka.consumer.invoice-topic");
            requireText(subscriptionTopic, "notification.kafka.consumer.subscription-topic");
            requireText(reminderTopic, "notification.kafka.consumer.reminder-topic");
            requireText(autoOffsetReset, "notification.kafka.consumer.auto-offset-reset");
            autoOffsetReset = autoOffsetReset.strip().toLowerCase(Locale.ROOT);
            if (!Set.of("earliest", "latest").contains(autoOffsetReset)) {
                throw new IllegalArgumentException("notification.kafka.consumer.auto-offset-reset must be earliest or latest");
            }
            if (maxPollRecords < 1 || maxPollRecords > 500) {
                throw new IllegalArgumentException("notification.kafka.consumer.max-poll-records must be between 1 and 500");
            }
            if (maxMessageBytes < 1024 || maxMessageBytes > 1024 * 1024) {
                throw new IllegalArgumentException("notification.kafka.consumer.max-message-bytes must be between 1024 and 1048576");
            }
            requirePositive(pollTimeout, "notification.kafka.consumer.poll-timeout");
            requirePositive(maxPollInterval, "notification.kafka.consumer.max-poll-interval");
            requirePositive(sessionTimeout, "notification.kafka.consumer.session-timeout");
            requirePositive(defaultApiTimeout, "notification.kafka.consumer.default-api-timeout");
            requirePositive(closeTimeout, "notification.kafka.consumer.close-timeout");
        }
    }

    /**
     * @param maxImmediateAttempts consecutive failures before declaring the partition suspended (it discards
     * nothing)
     */
    public record Retry(
        @DefaultValue("3") int maxImmediateAttempts,
        @DefaultValue("1s") Duration initialBackoff,
        @DefaultValue("30s") Duration maxBackoff
    ) {
        public Retry {
            if (maxImmediateAttempts < 1 || maxImmediateAttempts > 100) {
                throw new IllegalArgumentException("notification.kafka.retry.max-immediate-attempts must be between 1 and 100");
            }
            requirePositive(initialBackoff, "notification.kafka.retry.initial-backoff");
            requirePositive(maxBackoff, "notification.kafka.retry.max-backoff");
            if (maxBackoff.compareTo(initialBackoff) < 0) {
                throw new IllegalArgumentException("notification.kafka.retry.max-backoff must be >= initial-backoff");
            }
        }
    }

    public NotificationKafkaProperties {
        requireText(bootstrapServers, "notification.kafka.bootstrap-servers");
        requireText(clientId, "notification.kafka.client-id");
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        for (String key : properties.keySet()) {
            if (PROTECTED_KEYS.contains(key.strip().toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("notification.kafka.properties no puede definir " + key);
            }
        }
        // A retry wait (without a poll while the consumer is being created or after a poll failure) must not
        // come close to max.poll.interval, or the broker would expel the consumer from the group.
        if (retry.maxBackoff().multipliedBy(2).compareTo(consumer.maxPollInterval()) >= 0) {
            throw new IllegalArgumentException("notification.kafka.retry.max-backoff must be less than half of max-poll-interval");
        }
    }

    /** Client properties; kafka-messaging sets {@code enable.auto.commit=false} and the deserializers. */
    public Properties clientProperties() {
        var clientProperties = new Properties();
        clientProperties.putAll(properties);
        clientProperties.put("client.id", clientId);
        clientProperties.put("auto.offset.reset", consumer.autoOffsetReset());
        clientProperties.put("max.poll.records", Integer.toString(consumer.maxPollRecords()));
        clientProperties.put("max.poll.interval.ms", Long.toString(consumer.maxPollInterval().toMillis()));
        clientProperties.put("session.timeout.ms", Long.toString(consumer.sessionTimeout().toMillis()));
        clientProperties.put("default.api.timeout.ms", Long.toString(consumer.defaultApiTimeout().toMillis()));
        // The infrastructure (kafka-init) creates the topic with its retention; the consumer never creates it.
        clientProperties.put("allow.auto.create.topics", "false");
        clientProperties.put("enable.auto.commit", "false");
        return clientProperties;
    }

    public ConsumerOptions consumerOptions() {
        return new ConsumerOptions(consumer.pollTimeout(), retry.initialBackoff(), retry.maxBackoff(),
            retry.maxImmediateAttempts(), consumer.closeTimeout());
    }

    /** Without the values of {@code properties}: they may contain credentials. */
    @Override
    public String toString() {
        return "NotificationKafkaProperties[bootstrapServers=" + bootstrapServers + ", clientId=" + clientId
            + ", consumer=" + consumer + ", retry=" + retry + ", properties=" + properties.keySet() + "]";
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + " is required");
        }
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + " must be positive");
        }
    }
}
