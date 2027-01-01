package com.sanigest.notification.config;

import com.sanigest.contract.billing.event.CollectionReminderEvent;
import com.sanigest.contract.billing.event.InvoiceIssuedEvent;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent;
import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.MessagingService;
import com.sanigest.notification.config.properties.NotificationKafkaProperties;
import com.sanigest.notification.messaging.consumer.CompanyInvitationKafkaConsumer;
import com.sanigest.notification.messaging.validation.CollectionReminderEventValidator;
import com.sanigest.notification.messaging.validation.EventValidator;
import com.sanigest.notification.messaging.validation.InvoiceIssuedEventValidator;
import com.sanigest.notification.messaging.validation.SubscriptionNoticeEventValidator;
import com.sanigest.notification.metrics.InboxMetrics;
import com.sanigest.notification.service.InboxEventService;
import com.sanigest.notification.service.RejectedMessageService;

import java.time.Clock;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Kafka consumers of invitations, issued invoices and subscription notices (same group, one thread per topic). With {@code notification.kafka.consumer.enabled=false} no Kafka client or
 * subscription is created (isolated tests). The {@link MessagingService} is consumer-only (without a
 * producer) and the consumer is created on its own thread with retries: a broker that is down does not prevent startup.
 * The consumer is a {@code SmartLifecycle}: it stops before the beans are destroyed (DataSource included).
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

        @Bean
        CompanyInvitationKafkaConsumer invoiceIssuedKafkaConsumer(MessagingService messaging,
                                                                  InvoiceIssuedEventValidator validator,
                                                                  InboxEventService inbox,
                                                                  RejectedMessageService quarantine,
                                                                  InboxMetrics metrics,
                                                                  NotificationKafkaProperties properties,
                                                                  Clock clock) {
            return new CompanyInvitationKafkaConsumer(CompanyInvitationKafkaConsumer.INVOICE_CONSUMER_NAME,
                InvoiceIssuedEvent.EVENT_TYPE, InvoiceIssuedEvent.EVENT_VERSION, messaging, validator, inbox,
                quarantine, metrics, properties.consumer().invoiceTopic(), properties.consumerOptions(), clock);
        }

        @Bean
        CompanyInvitationKafkaConsumer subscriptionNoticeKafkaConsumer(MessagingService messaging,
                                                                       SubscriptionNoticeEventValidator validator,
                                                                       InboxEventService inbox,
                                                                       RejectedMessageService quarantine,
                                                                       InboxMetrics metrics,
                                                                       NotificationKafkaProperties properties,
                                                                       Clock clock) {
            return new CompanyInvitationKafkaConsumer(CompanyInvitationKafkaConsumer.SUBSCRIPTION_CONSUMER_NAME,
                SubscriptionNoticeEvent.EVENT_TYPE, SubscriptionNoticeEvent.EVENT_VERSION, messaging, validator, inbox,
                quarantine, metrics, properties.consumer().subscriptionTopic(), properties.consumerOptions(), clock);
        }

        @Bean
        CompanyInvitationKafkaConsumer collectionReminderKafkaConsumer(MessagingService messaging,
                                                                       CollectionReminderEventValidator validator,
                                                                       InboxEventService inbox,
                                                                       RejectedMessageService quarantine,
                                                                       InboxMetrics metrics,
                                                                       NotificationKafkaProperties properties,
                                                                       Clock clock) {
            return new CompanyInvitationKafkaConsumer(CompanyInvitationKafkaConsumer.REMINDER_CONSUMER_NAME,
                CollectionReminderEvent.EVENT_TYPE, CollectionReminderEvent.EVENT_VERSION, messaging, validator, inbox,
                quarantine, metrics, properties.consumer().reminderTopic(), properties.consumerOptions(), clock);
        }
    }
}
