package com.sanigest.company.config;

import com.sanigest.company.policy.OutboxRetryPolicy;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.MessagingService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * Company Service's Kafka producer, through kafka-messaging: a single producer, reused and closed on shutdown.
 * It is lazy: it is created in the publisher's first round, so an unreachable Kafka (even without DNS
 * resolution) prevents neither starting the service nor creating invitations; if the creation fails, the next
 * round tries again.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CompanyKafkaProperties.class, OutboxPublisherProperties.class})
public class KafkaConfiguration {

    @Bean(destroyMethod = "close")
    @Lazy
    public MessagingService messagingService(CompanyKafkaProperties kafka) {
        return new KafkaMessagingService(kafka.bootstrapServers(), kafka.clientId(), kafka.clientProperties(), kafka.closeTimeout());
    }

    @Bean
    public OutboxRetryPolicy outboxRetryPolicy(OutboxPublisherProperties properties) {
        return new OutboxRetryPolicy(properties);
    }
}
