package com.sanigest.catalog.config;

import com.sanigest.catalog.messaging.StockMovementConsumer;
import com.sanigest.catalog.service.StockMovementService;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumidor de movimientos de existencias. El {@link MessagingService} es solo consumidor y crea el consumidor en su
 * propio hilo con reintentos: un broker caído no impide arrancar ni servir el catálogo. Con
 * {@code catalog.kafka.enabled=false} no se crea ningún cliente Kafka.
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
