package com.sanigest.notification.config;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.notification.validation.EventValidator;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.messaging.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.service.RejectedMessageService;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Consumidor Kafka de invitaciones. Con {@code notification.kafka.consumer.enabled=false} no se crea ningún
 * cliente Kafka ni suscripción (pruebas aisladas). El {@link MessagingService} es solo consumidor (sin
 * productor) y el consumidor se crea en su propio hilo con reintentos: un broker caído no impide arrancar.
 * El consumidor es un {@code SmartLifecycle}: se detiene antes de destruir los beans (DataSource incluido).
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(NotificationKafkaProperties.class)
public class KafkaConsumerConfiguration {

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "notification.kafka.consumer", name = "enabled", havingValue = "true",
        matchIfMissing = true)
    static class Enabled {

        @Bean(destroyMethod = "close")
        MessagingService notificationMessagingService(NotificationKafkaProperties properties) {
            return KafkaMessagingService.forConsumers(properties.bootstrapServers(), properties.consumer().groupId(),
                properties.clientProperties());
        }

        @Bean
        CompanyInvitationKafkaConsumer companyInvitationKafkaConsumer(MessagingService messaging, EventValidator validator,
                                                                      InboxEventService inbox,
                                                                      RejectedMessageService quarantine,
                                                                      InboxMetrics metrics,
                                                                      NotificationKafkaProperties properties,
                                                                      Clock clock) {
            return new CompanyInvitationKafkaConsumer(messaging, validator, inbox, quarantine, metrics,
                properties.consumer().invitationTopic(), properties.consumerOptions(), clock);
        }
    }
}
