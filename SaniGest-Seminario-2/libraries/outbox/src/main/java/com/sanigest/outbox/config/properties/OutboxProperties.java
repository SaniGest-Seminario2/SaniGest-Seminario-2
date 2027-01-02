package com.sanigest.outbox.config.properties;

import com.sanigest.contract.audit.event.DocumentAuditedEvent;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Outbox configuration ({@code sanigest.outbox.*}). Validated at startup: an inconsistent configuration prevents
 * the service from starting instead of publishing with degraded guarantees.
 *
 * @param enabled         turns on the publisher; with {@code false} the events are recorded and stay PENDING
 * @param pollInterval    wait between rounds
 * @param batchSize       maximum events claimed per round
 * @param leaseDuration   validity of a claim; once it expires, another instance can recover the event
 * @param publishTimeout  maximum wait for Kafka's confirmation of a round
 * @param maxAttempts     attempts per event before moving to FAILED
 * @param initialBackoff  wait before the first retry
 * @param maxBackoff      maximum wait between retries
 * @param shutdownTimeout maximum wait for the round in progress when shutting down
 * @param kafka           Kafka producer
 * @param auditTopic      where the audit of the business documents is published
 */
@ConfigurationProperties("sanigest.outbox")
public record OutboxProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("2s") Duration pollInterval,
    @DefaultValue("50") int batchSize,
    @DefaultValue("2m") Duration leaseDuration,
    @DefaultValue("15s") Duration publishTimeout,
    @DefaultValue("10") int maxAttempts,
    @DefaultValue("5s") Duration initialBackoff,
    @DefaultValue("30m") Duration maxBackoff,
    @DefaultValue("5s") Duration shutdownTimeout,
    @DefaultValue Kafka kafka,
    @DefaultValue(DocumentAuditedEvent.DEFAULT_TOPIC) String auditTopic
) {

    public OutboxProperties {
        requirePositive(pollInterval, "poll-interval");
        requirePositive(leaseDuration, "lease-duration");
        requirePositive(publishTimeout, "publish-timeout");
        requirePositive(initialBackoff, "initial-backoff");
        requirePositive(maxBackoff, "max-backoff");
        requirePositive(shutdownTimeout, "shutdown-timeout");
        Objects.requireNonNull(kafka, "kafka");
        Objects.requireNonNull(auditTopic, "auditTopic");
        if (batchSize < 1 || batchSize > 500) throw invalidProperty("batch-size must be between 1 and 500");
        if (maxAttempts < 1 || maxAttempts > 100) throw invalidProperty("max-attempts must be between 1 and 100");
        if (maxBackoff.compareTo(initialBackoff) < 0) throw invalidProperty("max-backoff must be >= initial-backoff");
        // The round publishes its batch in parallel and waits publish-timeout: the lease covers the round with margin.
        if (leaseDuration.compareTo(publishTimeout.multipliedBy(2)) < 0) {
            throw invalidProperty("lease-duration must be at least twice publish-timeout");
        }
        // Otherwise, almost all failures would be ambiguous timeouts instead of specific Kafka client errors.
        if (publishTimeout.compareTo(kafka.maxBlock().plus(kafka.deliveryTimeout())) <= 0) {
            throw invalidProperty("publish-timeout must exceed kafka.max-block + kafka.delivery-timeout");
        }
    }

    /**
     * Kafka producer. {@code acks=all} and idempotence are fixed; {@code properties} is for TLS/SASL and cannot
     * change the protected keys. Sensitive values come from environment variables or secrets.
     *
     * @param clientId empty = {@code spring.application.name}
     */
    public record Kafka(
        @DefaultValue("localhost:9092") String bootstrapServers,
        @DefaultValue("") String clientId,
        @DefaultValue("5s") Duration requestTimeout,
        @DefaultValue("10s") Duration deliveryTimeout,
        @DefaultValue("3s") Duration maxBlock,
        @DefaultValue("5s") Duration closeTimeout,
        Map<String, String> properties
    ) {
        static final Duration LINGER = Duration.ofMillis(5);

        static final Set<String> PROTECTED_KEYS = Set.of(
            ProducerConfig.ACKS_CONFIG, ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
            ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, ProducerConfig.MAX_BLOCK_MS_CONFIG, ProducerConfig.RETRIES_CONFIG,
            ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
            ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
            ProducerConfig.CLIENT_ID_CONFIG, ProducerConfig.TRANSACTIONAL_ID_CONFIG);

        public Kafka {
            if (bootstrapServers == null || bootstrapServers.isBlank()) {
                throw invalidProperty("kafka.bootstrap-servers is required");
            }
            clientId = clientId == null ? "" : clientId.strip();
            if (!clientId.isEmpty() && !clientId.matches("[A-Za-z0-9._-]{1,100}")) {
                throw invalidProperty("kafka.client-id is not valid");
            }
            requirePositive(requestTimeout, "kafka.request-timeout");
            requirePositive(deliveryTimeout, "kafka.delivery-timeout");
            requirePositive(maxBlock, "kafka.max-block");
            Objects.requireNonNull(closeTimeout, "kafka.close-timeout");
            if (deliveryTimeout.compareTo(requestTimeout.plus(LINGER)) < 0) {
                throw invalidProperty("kafka.delivery-timeout must be greater than request-timeout + linger");
            }
            properties = properties == null ? Map.of() : Map.copyOf(properties);
            for (String key : properties.keySet()) {
                if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                    throw invalidProperty("kafka.properties no puede definir " + key);
                }
            }
        }

        /** Client properties: first the additional ones and then the fixed ones, which always prevail. */
        public Properties clientProperties(String effectiveClientId) {
            Properties result = new Properties();
            result.putAll(properties);
            result.put(ProducerConfig.CLIENT_ID_CONFIG, effectiveClientId);
            result.put(ProducerConfig.ACKS_CONFIG, "all");
            result.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
            result.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, "5");
            result.put(ProducerConfig.LINGER_MS_CONFIG, String.valueOf(LINGER.toMillis()));
            result.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, String.valueOf(requestTimeout.toMillis()));
            result.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, String.valueOf(deliveryTimeout.toMillis()));
            result.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, String.valueOf(maxBlock.toMillis()));
            return result;
        }

        /** Without the values of {@code properties}: they may contain credentials. */
        @Override
        public String toString() {
            return "Kafka[bootstrapServers=" + bootstrapServers + ", clientId=" + clientId + ", properties="
                + properties.keySet() + "]";
        }
    }

    private static void requirePositive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) throw invalidProperty(name + " must be positive");
    }

    private static IllegalArgumentException invalidProperty(String message) {
        return new IllegalArgumentException("sanigest.outbox." + message);
    }
}
