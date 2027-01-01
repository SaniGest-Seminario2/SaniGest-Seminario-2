package com.sanigest.company.config;

import com.sanigest.company.config.properties.CompanyKafkaProperties;
import com.sanigest.company.messaging.consumer.DocumentAuditConsumer;
import com.sanigest.company.service.AuditLogService;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.ConsumerOptions;
import com.sanigest.messaging.kafka.contract.MessagingService;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumer of the audit of documents. It creates the client on its own thread with retries: a broker that is down
 * does not prevent startup. With {@code company.kafka.enabled=false} it is not created.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CompanyKafkaProperties.class)
public class KafkaConsumerConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "company.kafka", name = "enabled", havingValue = "true", matchIfMissing = true)
    static class Enabled {

        @Bean(destroyMethod = "close")
        MessagingService companyMessagingService(CompanyKafkaProperties properties) {
            return KafkaMessagingService.forConsumers(properties.bootstrapServers(), properties.groupId(),
                properties.clientProperties());
        }

        @Bean
        DocumentAuditConsumer documentAuditConsumer(MessagingService messaging, AuditLogService service,
                CompanyKafkaProperties properties) {
            return new DocumentAuditConsumer(messaging, service, properties.auditTopic(),
                ConsumerOptions.defaults());
        }
    }
}
