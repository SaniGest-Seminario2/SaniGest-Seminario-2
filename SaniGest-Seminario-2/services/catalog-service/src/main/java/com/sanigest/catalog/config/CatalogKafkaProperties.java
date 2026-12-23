package com.sanigest.catalog.config;

import com.sanigest.contract.inventory.event.StockMovementEvent;

import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Consumidor Kafka de movimientos de existencias ({@code catalog.kafka.*}).
 *
 * @param enabled             con {@code false} no se crea ningún cliente Kafka (pruebas aisladas)
 * @param groupId             grupo de consumidores; cambiarlo vuelve a leer el topic desde el principio
 *                            (inofensivo: el inbox deduplica, pero no debe cambiarse sin motivo)
 * @param stockMovementsTopic topic de {@link StockMovementEvent}
 * @param properties          seguridad del cliente (TLS/SASL); no puede cambiar las claves protegidas
 */
@ConfigurationProperties("catalog.kafka")
public record CatalogKafkaProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("localhost:9092") String bootstrapServers,
    @DefaultValue("sanigest-catalog-service-v1") String groupId,
    @DefaultValue(StockMovementEvent.DEFAULT_TOPIC) String stockMovementsTopic,
    Map<String, String> properties
) {

    static final Set<String> PROTECTED_KEYS = Set.of(ConsumerConfig.GROUP_ID_CONFIG,
        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG);

    public CatalogKafkaProperties {
        if (bootstrapServers == null || bootstrapServers.isBlank()) {
            throw new IllegalArgumentException("catalog.kafka.bootstrap-servers es obligatorio");
        }
        if (groupId == null || !groupId.matches("[A-Za-z0-9._-]{1,100}")) {
            throw new IllegalArgumentException("catalog.kafka.group-id no es válido");
        }
        if (stockMovementsTopic == null || !stockMovementsTopic.matches("[A-Za-z0-9._-]{1,249}")) {
            throw new IllegalArgumentException("catalog.kafka.stock-movements-topic no es válido");
        }
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        for (String key : properties.keySet()) {
            if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("catalog.kafka.properties no puede definir " + key);
            }
        }
    }

    /** Un grupo nuevo empieza por el principio del topic: ningún movimiento retenido se pierde. */
    public Properties clientProperties() {
        Properties result = new Properties();
        result.putAll(properties);
        result.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        result.put(ConsumerConfig.CLIENT_ID_CONFIG, "catalog-service-stock");
        return result;
    }

    /** Sin valores de {@code properties}: pueden contener credenciales. */
    @Override
    public String toString() {
        return "CatalogKafkaProperties[enabled=" + enabled + ", bootstrapServers=" + bootstrapServers + ", groupId="
            + groupId + ", topic=" + stockMovementsTopic + ", properties=" + properties.keySet() + "]";
    }
}
