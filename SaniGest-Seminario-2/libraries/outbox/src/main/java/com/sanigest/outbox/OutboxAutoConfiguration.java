package com.sanigest.outbox;

import com.sanigest.messaging.kafka.KafkaMessagingService;

import java.time.Clock;

import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.json.JsonMapper;

/**
 * Registra {@link OutboxWriter} y, con {@code sanigest.outbox.enabled=true} (por defecto), {@link OutboxRelay}. El
 * servicio solo tiene que añadir {@code classpath:db/sanigest-outbox.sql} a {@code spring.sql.init.schema-locations}
 * y llamar a {@link OutboxWriter#append} dentro de su transacción.
 */
@AutoConfiguration(afterName = {
    "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
    "org.springframework.boot.jdbc.autoconfigure.DataSourceTransactionManagerAutoConfiguration",
    "org.springframework.boot.hibernate.autoconfigure.HibernateJpaAutoConfiguration",
    "org.springframework.boot.transaction.autoconfigure.TransactionAutoConfiguration"})
@ConditionalOnBean(DataSource.class)
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    OutboxRepository outboxRepository(DataSource dataSource) {
        // JdbcClient sobre el DataSource: participa en la transacción activa (JPA o JDBC) del mismo DataSource.
        return new OutboxRepository(JdbcClient.create(dataSource));
    }

    @Bean
    @ConditionalOnMissingBean
    OutboxWriter outboxWriter(OutboxRepository repository, ObjectProvider<Clock> clock) {
        return new OutboxWriter(repository, JsonMapper.builder().build(), clock.getIfAvailable(Clock::systemUTC));
    }

    @Bean
    @ConditionalOnMissingBean
    @ConditionalOnProperty(prefix = "sanigest.outbox", name = "enabled", havingValue = "true", matchIfMissing = true)
    OutboxRelay outboxRelay(OutboxRepository repository, PlatformTransactionManager transactionManager,
                            OutboxProperties properties, ObjectProvider<Clock> clock, Environment environment) {
        var kafka = properties.kafka();
        String clientId = kafka.clientId().isEmpty()
            ? environment.getProperty("spring.application.name", "sanigest-service") + "-outbox"
            : kafka.clientId();
        return new OutboxRelay(
            () -> new KafkaMessagingService(kafka.bootstrapServers(), clientId, kafka.clientProperties(clientId),
                kafka.closeTimeout()),
            repository, new TransactionTemplate(transactionManager), new OutboxRetryPolicy(properties), properties,
            clock.getIfAvailable(Clock::systemUTC));
    }
}
