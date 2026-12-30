package com.sanigest.company.config;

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
 * Company Service's Kafka connection and producer ({@code company.kafka.*}).
 * <p>
 * {@code acks=all} and {@code enable.idempotence=true} are fixed: they cannot be overridden from
 * {@code properties}. {@code properties} exists for the client's security (TLS/SASL) in real environments;
 * sensitive values must come from environment variables or secrets, never versioned.
 *
 * @param bootstrapServers brokers ({@code kafka:19092} inside Docker Compose)
 * @param clientId the producer's {@code client.id}; also used as the group (the service does not consume)
 * @param closeTimeout     maximum wait when closing the producer
 * @param producer         the producer's bounded timeouts
 * @param properties       additional client properties (for example {@code security.protocol})
 */
@ConfigurationProperties("company.kafka")
public record CompanyKafkaProperties(
    @DefaultValue("localhost:9092") String bootstrapServers,
    @DefaultValue("company-service") String clientId,
    @DefaultValue("5s") Duration closeTimeout,
    @DefaultValue Producer producer,
    Map<String, String> properties
) {

    /** Keys that the service sets and {@code properties} cannot change. */
    static final Set<String> PROTECTED_KEYS = Set.of(
        ProducerConfig.ACKS_CONFIG,
        ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
        ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG,
        ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG,
        ProducerConfig.MAX_BLOCK_MS_CONFIG,
        ProducerConfig.RETRY_BACKOFF_MS_CONFIG,
        ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION,
        ProducerConfig.RETRIES_CONFIG,
        ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG,
        ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG,
        ProducerConfig.BOOTSTRAP_SERVERS_CONFIG,
        ProducerConfig.CLIENT_ID_CONFIG,
        ProducerConfig.TRANSACTIONAL_ID_CONFIG
    );

    public CompanyKafkaProperties {
        if (bootstrapServers == null || bootstrapServers.isBlank()) {
            throw new IllegalArgumentException("company.kafka.bootstrap-servers es obligatorio");
        }
        if (clientId == null || !clientId.matches("[A-Za-z0-9._-]{1,100}")) {
            throw new IllegalArgumentException("company.kafka.client-id no es válido");
        }
        Objects.requireNonNull(closeTimeout, "close-timeout");
        if (closeTimeout.isNegative()) {
            throw new IllegalArgumentException("company.kafka.close-timeout no puede ser negativo");
        }
        Objects.requireNonNull(producer, "producer");
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        for (String key : properties.keySet()) {
            if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                // Only the key's name: the value could be sensitive.
                throw new IllegalArgumentException("company.kafka.properties no puede definir " + key);
            }
        }
    }

    /**
     * Producer timeouts. All bounded: no publication waits indefinitely.
     *
     * @param requestTimeout wait for each request to the broker
     * @param deliveryTimeout Kafka's total time to deliver a record, internal retries included
     * @param maxBlock       maximum wait of {@code send()} (metadata or full buffer) before failing
     * @param retryBackoff   pause between the client's internal retries
     * @param maxInFlight    in-flight requests per connection; with idempotence it must be ≤ 5
     */
    public record Producer(
        @DefaultValue("5s") Duration requestTimeout,
        @DefaultValue("10s") Duration deliveryTimeout,
        @DefaultValue("3s") Duration maxBlock,
        @DefaultValue("200ms") Duration retryBackoff,
        @DefaultValue("5") int maxInFlight
    ) {
        public Producer {
            for (var entry : Map.of("request-timeout", requestTimeout, "delivery-timeout", deliveryTimeout,
                "max-block", maxBlock, "retry-backoff", retryBackoff).entrySet()) {
                if (entry.getValue() == null || entry.getValue().isZero() || entry.getValue().isNegative()) {
                    throw new IllegalArgumentException("company.kafka.producer." + entry.getKey() + " debe ser positivo");
                }
            }
            // Kafka requires delivery.timeout.ms >= linger.ms + request.timeout.ms.
            if (deliveryTimeout.compareTo(requestTimeout.plus(LINGER)) < 0) {
                throw new IllegalArgumentException(
                    "company.kafka.producer.delivery-timeout debe ser mayor que request-timeout + linger");
            }
            if (maxInFlight < 1 || maxInFlight > 5) {
                throw new IllegalArgumentException("company.kafka.producer.max-in-flight debe estar entre 1 y 5 (idempotencia)");
            }
        }

        /** Maximum time in which Kafka resolves a send on its own: blocking of send() plus delivery. */
        public Duration worstCaseCompletion() {
            return maxBlock.plus(deliveryTimeout);
        }
    }

    static final Duration LINGER = Duration.ofMillis(5);

    /** Client properties: first the additional ones and then the fixed ones, which always prevail. */
    public Properties clientProperties() {
        Properties result = new Properties();
        result.putAll(properties);
        result.put(ProducerConfig.CLIENT_ID_CONFIG, clientId);
        result.put(ProducerConfig.ACKS_CONFIG, "all");
        result.put(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
        result.put(ProducerConfig.LINGER_MS_CONFIG, String.valueOf(LINGER.toMillis()));
        result.put(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, millis(producer.requestTimeout()));
        result.put(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, millis(producer.deliveryTimeout()));
        result.put(ProducerConfig.MAX_BLOCK_MS_CONFIG, millis(producer.maxBlock()));
        result.put(ProducerConfig.RETRY_BACKOFF_MS_CONFIG, millis(producer.retryBackoff()));
        result.put(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION, String.valueOf(producer.maxInFlight()));
        return result;
    }

    private static String millis(Duration duration) {
        return String.valueOf(duration.toMillis());
    }

    /** Without {@code properties}: they may contain SASL credentials or keystore paths. */
    @Override
    public String toString() {
        return "CompanyKafkaProperties[bootstrapServers=" + bootstrapServers + ", clientId=" + clientId
            + ", producer=" + producer + ", properties=" + properties.keySet() + "]";
    }
}
