package com.sanigest.billing.config.properties;

import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;

import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Kafka consumer of supplier payments ({@code billing.kafka.*}). The producer is the outbox
 * ({@code sanigest.outbox.kafka.*}), with its own configuration.
 *
 * @param enabled               with {@code false} the consumer is not created (isolated tests)
 * @param groupId               consumer group; changing it reads the topic again (harmless: it is deduplicated)
 * @param supplierPaymentsTopic topic of {@link SupplierPaymentRegisteredEvent}
 * @param properties            client security (TLS/SASL); it cannot change the protected keys
 */
@ConfigurationProperties("billing.kafka")
public record BillingKafkaProperties(
    @DefaultValue("true") boolean enabled,
    @DefaultValue("localhost:9092") String bootstrapServers,
    @DefaultValue("sanigest-billing-service-v1") String groupId,
    @DefaultValue(SupplierPaymentRegisteredEvent.DEFAULT_TOPIC) String supplierPaymentsTopic,
    Map<String, String> properties
) {

    static final Set<String> PROTECTED_KEYS = Set.of(ConsumerConfig.GROUP_ID_CONFIG,
        ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG,
        ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
        ConsumerConfig.AUTO_OFFSET_RESET_CONFIG);

    public BillingKafkaProperties {
        if (bootstrapServers == null || bootstrapServers.isBlank()) {
            throw new IllegalArgumentException("billing.kafka.bootstrap-servers is required");
        }
        if (groupId == null || !groupId.matches("[A-Za-z0-9._-]{1,100}")) {
            throw new IllegalArgumentException("billing.kafka.group-id is not valid");
        }
        if (supplierPaymentsTopic == null || !supplierPaymentsTopic.matches("[A-Za-z0-9._-]{1,249}")) {
            throw new IllegalArgumentException("billing.kafka.supplier-payments-topic is not valid");
        }
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        for (String key : properties.keySet()) {
            if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("billing.kafka.properties no puede definir " + key);
            }
        }
    }

    /** A new group starts from the beginning of the topic: no retained payment is lost. */
    public Properties clientProperties() {
        Properties result = new Properties();
        result.putAll(properties);
        result.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        result.put(ConsumerConfig.CLIENT_ID_CONFIG, "billing-service-supplier-payments");
        return result;
    }

    /** Without the values of {@code properties}: they may contain credentials. */
    @Override
    public String toString() {
        return "BillingKafkaProperties[enabled=" + enabled + ", bootstrapServers=" + bootstrapServers + ", groupId="
            + groupId + ", topic=" + supplierPaymentsTopic + ", properties=" + properties.keySet() + "]";
    }
}
