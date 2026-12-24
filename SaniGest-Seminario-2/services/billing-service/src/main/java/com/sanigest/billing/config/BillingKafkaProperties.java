package com.sanigest.billing.config;

import com.sanigest.contract.purchasing.event.SupplierPaymentRegisteredEvent;

import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Consumidor Kafka de pagos a proveedores ({@code billing.kafka.*}). El productor es el outbox
 * ({@code sanigest.outbox.kafka.*}), con su propia configuración.
 *
 * @param enabled               con {@code false} no se crea el consumidor (pruebas aisladas)
 * @param groupId               grupo de consumidores; cambiarlo vuelve a leer el topic (inofensivo: se deduplica)
 * @param supplierPaymentsTopic topic de {@link SupplierPaymentRegisteredEvent}
 * @param properties            seguridad del cliente (TLS/SASL); no puede cambiar las claves protegidas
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
            throw new IllegalArgumentException("billing.kafka.bootstrap-servers es obligatorio");
        }
        if (groupId == null || !groupId.matches("[A-Za-z0-9._-]{1,100}")) {
            throw new IllegalArgumentException("billing.kafka.group-id no es válido");
        }
        if (supplierPaymentsTopic == null || !supplierPaymentsTopic.matches("[A-Za-z0-9._-]{1,249}")) {
            throw new IllegalArgumentException("billing.kafka.supplier-payments-topic no es válido");
        }
        properties = properties == null ? Map.of() : Map.copyOf(properties);
        for (String key : properties.keySet()) {
            if (PROTECTED_KEYS.contains(key.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("billing.kafka.properties no puede definir " + key);
            }
        }
    }

    /** Un grupo nuevo empieza por el principio del topic: ningún pago retenido se pierde. */
    public Properties clientProperties() {
        Properties result = new Properties();
        result.putAll(properties);
        result.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        result.put(ConsumerConfig.CLIENT_ID_CONFIG, "billing-service-supplier-payments");
        return result;
    }

    /** Sin valores de {@code properties}: pueden contener credenciales. */
    @Override
    public String toString() {
        return "BillingKafkaProperties[enabled=" + enabled + ", bootstrapServers=" + bootstrapServers + ", groupId="
            + groupId + ", topic=" + supplierPaymentsTopic + ", properties=" + properties.keySet() + "]";
    }
}
