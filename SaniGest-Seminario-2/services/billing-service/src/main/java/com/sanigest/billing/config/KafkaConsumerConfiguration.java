package com.sanigest.billing.config;

import com.sanigest.billing.messaging.SupplierPaymentConsumer;
import com.sanigest.billing.service.SupplierPaymentMovementService;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumidor de pagos a proveedores. Crea el cliente en su propio hilo con reintentos: un broker caído no impide
 * arrancar ni facturar. Con {@code billing.kafka.enabled=false} no se crea.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(BillingKafkaProperties.class)
public class KafkaConsumerConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "billing.kafka", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class Enabled {

        @Bean(destroyMethod = "close")
        MessagingService billingMessagingService(BillingKafkaProperties properties) {
            return KafkaMessagingService.forConsumers(properties.bootstrapServers(), properties.groupId(),
                properties.clientProperties());
        }

        @Bean
        SupplierPaymentConsumer supplierPaymentConsumer(MessagingService messaging,
                SupplierPaymentMovementService service, BillingKafkaProperties properties) {
            return new SupplierPaymentConsumer(messaging, service, properties.supplierPaymentsTopic(),
                ConsumerOptions.defaults());
        }
    }
}
