package com.sanigest.billing.config;

import com.sanigest.billing.config.properties.BillingKafkaProperties;
import com.sanigest.billing.messaging.consumer.SupplierPaymentConsumer;
import com.sanigest.billing.service.SupplierPaymentMovementService;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumer of supplier payments. It creates the client on its own thread with retries: a broker that is down
 * prevents neither startup nor invoicing. With {@code billing.kafka.enabled=false} it is not created.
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
