package com.sanigest.outbox;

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
 * Configuración del outbox ({@code sanigest.outbox.*}). Se valida al arrancar: una configuración incoherente impide
 * iniciar el servicio en lugar de publicar con garantías degradadas.
 *
 * @param enabled         activa el publicador; con {@code false} los eventos se registran y quedan en PENDING
 * @param pollInterval    espera entre rondas
 * @param batchSize       máximo de eventos reclamados por ronda
 * @param leaseDuration   validez de una reclamación; al vencer, otra instancia puede recuperar el evento
 * @param publishTimeout  espera máxima de la confirmación de Kafka de una ronda
 * @param maxAttempts     intentos por evento antes de pasar a FAILED
 * @param initialBackoff  espera del primer reintento
 * @param maxBackoff      espera máxima entre reintentos
 * @param shutdownTimeout espera máxima de la ronda en curso al apagar
 * @param kafka           productor Kafka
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
    @DefaultValue Kafka kafka
) {

    public OutboxProperties {
        positive(pollInterval, "poll-interval");
        positive(leaseDuration, "lease-duration");
        positive(publishTimeout, "publish-timeout");
        positive(initialBackoff, "initial-backoff");
        positive(maxBackoff, "max-backoff");
        positive(shutdownTimeout, "shutdown-timeout");
        Objects.requireNonNull(kafka, "kafka");
        if (batchSize < 1 || batchSize > 500) throw invalid("batch-size debe estar entre 1 y 500");
        if (maxAttempts < 1 || maxAttempts > 100) throw invalid("max-attempts debe estar entre 1 y 100");
        if (maxBackoff.compareTo(initialBackoff) < 0) throw invalid("max-backoff debe ser >= initial-backoff");
        // La ronda publica su lote en paralelo y espera publish-timeout: el lease cubre la ronda con margen.
        if (leaseDuration.compareTo(publishTimeout.multipliedBy(2)) < 0) {
            throw invalid("lease-duration debe ser al menos el doble de publish-timeout");
        }
        // Si no, casi todos los fallos serían timeouts ambiguos en lugar de errores concretos del cliente Kafka.
        if (publishTimeout.compareTo(kafka.maxBlock().plus(kafka.deliveryTimeout())) <= 0) {
            throw invalid("publish-timeout debe superar kafka.max-block + kafka.delivery-timeout");
        }
    }

    /**
     * Productor Kafka. {@code acks=all} e idempotencia son fijos; {@code properties} sirve para TLS/SASL y no puede
     * cambiar las claves protegidas. Los valores sensibles llegan por variables de entorno o secretos.
     *
     * @param clientId vacío = {@code spring.application.name}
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
                throw invalid("kafka.bootstrap-servers es obligatorio");
            }
            clientId = clientId == null ? "" : clientId.strip();
            if (!clientId.isEmpty() && !clientId.matches("[A-Za-z0-9._-]{1,100}")) {
                throw invalid("kafka.client-id no es válido");
            }
            positive(requestTimeout, "kafka.request-timeout");
            positive(deliveryTimeout, "kafka.delivery-timeout");
            positive(maxBlock, "kafka.max-block");
            Objects.requireNonNull(closeTimeout, "kafka.close-timeout");
            if (deliveryTimeout.compareTo(requestTimeout.plus(LINGER)) < 0) {
                throw invalid("kafka.delivery-timeout debe ser mayor que request-timeout + linger");
            }
            properties = properties == null ? Map.of() : Map.copyOf(properties);
            for (String key : properties.keySet()) {
                if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                    throw invalid("kafka.properties no puede definir " + key);
                }
            }
        }

        /** Propiedades del cliente: primero las adicionales y después las fijas, que siempre prevalecen. */
        Properties clientProperties(String effectiveClientId) {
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

        /** Sin valores de {@code properties}: pueden contener credenciales. */
        @Override
        public String toString() {
            return "Kafka[bootstrapServers=" + bootstrapServers + ", clientId=" + clientId + ", properties="
                + properties.keySet() + "]";
        }
    }

    private static void positive(Duration value, String name) {
        Objects.requireNonNull(value, name);
        if (value.isZero() || value.isNegative()) throw invalid(name + " debe ser positivo");
    }

    private static IllegalArgumentException invalid(String message) {
        return new IllegalArgumentException("sanigest.outbox." + message);
    }
}
