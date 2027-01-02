package com.sanigest.catalog.inventory.config.properties;

import com.sanigest.contract.inventory.event.StockMovementEvent;

import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Kafka consumer of stock movements ({@code catalog.kafka.*}).
 *
 * @param enabled             with {@code false} no Kafka client is created (isolated tests)
 * @param groupId             consumer group; changing it reads the topic again from the beginning
 *                            (harmless: the inbox deduplicates, but it must not be changed without a
 *                            reason)
 * @param stockMovementsTopic topic of {@link StockMovementEvent}
 * @param properties          client security (TLS/SASL); it cannot change the protected keys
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
            throw new IllegalArgumentException("catalog.kafka.bootstrap-servers is required");
        }
        if (groupId == null || !groupId.matches("[A-Za-z0-9._-]{1,100}")) {
            throw new IllegalArgumentException("catalog.kafka.group-id is not valid");
        }
        if (stockMovementsTopic == null || !stockMovementsTopic.matches("[A-Za-z0-9._-]{1,249}")) {
            throw new IllegalArgumentException("catalog.kafka.stock-movements-topic is not valid");
        }
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        for (String key : properties.keySet()) {
            if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("catalog.kafka.properties no puede definir " + key);
            }
        }
    }

    /** A new group starts from the beginning of the topic: no retained movement is lost. */
    public Properties clientProperties() {
        Properties result = new Properties();
        result.putAll(properties);
        result.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        result.put(ConsumerConfig.CLIENT_ID_CONFIG, "catalog-service-stock");
        return result;
    }

    /** Without the values of {@code properties}: they may contain credentials. */
    @Override
    public String toString() {
        return "CatalogKafkaProperties[enabled=" + enabled + ", bootstrapServers=" + bootstrapServers + ", groupId="
            + groupId + ", topic=" + stockMovementsTopic + ", properties=" + properties.keySet() + "]";
    }
}
