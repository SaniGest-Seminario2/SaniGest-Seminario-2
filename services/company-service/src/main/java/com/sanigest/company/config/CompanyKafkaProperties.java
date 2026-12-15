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
 * Conexión y productor Kafka de Company Service ({@code company.kafka.*}).
 * <p>
 * {@code acks=all} y {@code enable.idempotence=true} son fijos: no pueden sobrescribirse desde
 * {@code properties}. {@code properties} existe para la seguridad del cliente (TLS/SASL) en entornos reales;
 * los valores sensibles deben llegar por variables de entorno o secretos, nunca versionados.
 *
 * @param bootstrapServers brokers ({@code kafka:19092} dentro de Docker Compose)
 * @param clientId         {@code client.id} del productor; también se usa como grupo (el servicio no consume)
 * @param closeTimeout     espera máxima al cerrar el productor
 * @param producer         timeouts acotados del productor
 * @param properties       propiedades adicionales del cliente (por ejemplo {@code security.protocol})
 */
@ConfigurationProperties("company.kafka")
public record CompanyKafkaProperties(
    @DefaultValue("localhost:9092") String bootstrapServers,
    @DefaultValue("company-service") String clientId,
    @DefaultValue("5s") Duration closeTimeout,
    @DefaultValue Producer producer,
    Map<String, String> properties
) {

    /** Claves que fija el servicio y que {@code properties} no puede cambiar. */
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
                // Solo el nombre de la clave: el valor podría ser sensible.
                throw new IllegalArgumentException("company.kafka.properties no puede definir " + key);
            }
        }
    }

    /**
     * Timeouts del productor. Todos acotados: ninguna publicación espera indefinidamente.
     *
     * @param requestTimeout espera de cada petición al broker
     * @param deliveryTimeout tiempo total de Kafka para entregar un registro, reintentos internos incluidos
     * @param maxBlock       espera máxima de {@code send()} (metadatos o buffer lleno) antes de fallar
     * @param retryBackoff   pausa entre reintentos internos del cliente
     * @param maxInFlight    peticiones en vuelo por conexión; con idempotencia debe ser ≤ 5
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
            // Kafka exige delivery.timeout.ms >= linger.ms + request.timeout.ms.
            if (deliveryTimeout.compareTo(requestTimeout.plus(LINGER)) < 0) {
                throw new IllegalArgumentException(
                    "company.kafka.producer.delivery-timeout debe ser mayor que request-timeout + linger");
            }
            if (maxInFlight < 1 || maxInFlight > 5) {
                throw new IllegalArgumentException("company.kafka.producer.max-in-flight debe estar entre 1 y 5 (idempotencia)");
            }
        }

        /** Tiempo máximo en que Kafka resuelve un envío por sí mismo: bloqueo de send() más entrega. */
        public Duration worstCaseCompletion() {
            return maxBlock.plus(deliveryTimeout);
        }
    }

    static final Duration LINGER = Duration.ofMillis(5);

    /** Propiedades del cliente: primero las adicionales y después las fijas, que siempre prevalecen. */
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

    /** Sin {@code properties}: pueden contener credenciales SASL o rutas de keystores. */
    @Override
    public String toString() {
        return "CompanyKafkaProperties[bootstrapServers=" + bootstrapServers + ", clientId=" + clientId
            + ", producer=" + producer + ", properties=" + properties.keySet() + "]";
    }
}
