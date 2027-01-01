package com.sanigest.notification.config;

import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Decryption of invitation tokens: key provider and health indicator.
 * <p>
 * <b>Strategy for an invalid configuration</b> (decryption enabled, missing or malformed keys): the service starts
 * anyway, the Kafka consumer and the Inbox keep persisting events (with their encrypted material intact), the reason
 * is logged <b>only once</b> (without values) and the {@code invitationDecryption} indicator goes DOWN, which leaves
 * readiness DOWN. Liveness does not depend on it: a badly provisioned key does not cause a restart loop. No component
 * behaves as if decryption were available.
 * <p>
 * Independent availabilities: PostgreSQL ({@code db}), Kafka (the consumer retries on its thread), decryption
 * ({@code invitationDecryption}) and, in the future, SMTP.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InvitationDecryptionProperties.class)
public class InvitationDecryptionConfiguration {

    private static final Logger log = LoggerFactory.getLogger(InvitationDecryptionConfiguration.class);

    @Bean
    public ConfiguredDecryptionKeyProvider decryptionKeyProvider(InvitationDecryptionProperties properties) {
        var provider = ConfiguredDecryptionKeyProvider.from(properties);
        switch (provider.state()) {
            case DISABLED -> log.info("Invitation decryption disabled");
            case AVAILABLE -> log.info("Invitation decryption available: keyIds={}", provider.authorizedKeyIds());
            case MISCONFIGURED -> log.error("Invitation decryption NOT available due to invalid configuration: {}",
                provider.configurationError());
        }
        return provider;
    }

    /** It contributes as {@code invitationDecryption}: UP available, DOWN misconfigured, UNKNOWN disabled. */
    @Bean
    public HealthIndicator invitationDecryptionHealthIndicator(ConfiguredDecryptionKeyProvider provider) {
        return () -> switch (provider.state()) {
            case AVAILABLE -> Health.up().build();
            case MISCONFIGURED -> Health.down().build();
            case DISABLED -> Health.unknown().build();
        };
    }
}
