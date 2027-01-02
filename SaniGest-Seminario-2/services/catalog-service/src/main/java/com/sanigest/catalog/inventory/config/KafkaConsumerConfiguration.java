package com.sanigest.catalog.inventory.config;

import com.sanigest.catalog.inventory.config.properties.CatalogKafkaProperties;
import com.sanigest.catalog.inventory.messaging.consumer.StockMovementConsumer;
import com.sanigest.catalog.inventory.service.StockMovementService;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Stock movement consumer. The {@link MessagingService} is consumer-only and creates the consumer on its own thread
 * with retries: a broker that is down prevents neither startup nor serving the catalog. With
 * {@code catalog.kafka.enabled=false} no Kafka client is created.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CatalogKafkaProperties.class)
public class KafkaConsumerConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "catalog.kafka", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class Enabled {

        @Bean(destroyMethod = "close")
        MessagingService catalogMessagingService(CatalogKafkaProperties properties) {
            return KafkaMessagingService.forConsumers(properties.bootstrapServers(), properties.groupId(),
                properties.clientProperties());
        }

        @Bean
        StockMovementConsumer stockMovementConsumer(MessagingService messaging, StockMovementService service,
                                                    CatalogKafkaProperties properties) {
            return new StockMovementConsumer(messaging, service, properties.stockMovementsTopic(),
                ConsumerOptions.defaults());
        }
    }
}
