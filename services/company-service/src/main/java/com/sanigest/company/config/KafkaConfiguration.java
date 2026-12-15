package com.sanigest.company.config;

import com.sanigest.messaging.kafka.KafkaMessagingService;
import com.sanigest.messaging.kafka.contract.MessagingService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

/**
 * Productor Kafka de Company Service, mediante kafka-messaging: un único productor reutilizado y cerrado al
 * apagar. Es perezoso: se crea en la primera ronda del publicador, de modo que un Kafka inaccesible (incluso
 * sin resolución DNS) no impide arrancar el servicio ni crear invitaciones; si la creación falla, la siguiente
 * ronda lo vuelve a intentar.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({CompanyKafkaProperties.class, OutboxPublisherProperties.class})
public class KafkaConfiguration {

    @Bean(destroyMethod = "close")
    @Lazy
    public MessagingService messagingService(CompanyKafkaProperties kafka) {
        return new KafkaMessagingService(kafka.bootstrapServers(), kafka.clientId(), kafka.clientProperties(), kafka.closeTimeout());
    }
}
