package com.sanigest.notification.config;

import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.HealthIndicator;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Descifrado de tokens de invitación: proveedor de claves e indicador de salud.
 * <p>
 * <b>Estrategia ante configuración inválida</b> (descifrado habilitado, claves ausentes o mal formadas): el servicio
 * arranca igualmente, el consumidor Kafka y el Inbox siguen persistiendo eventos (con su material cifrado intacto),
 * se registra el motivo <b>una sola vez</b> (sin valores) y el indicador {@code invitationDecryption} pasa a DOWN, lo
 * que deja la readiness en DOWN. La liveness no depende de él: una clave mal provisionada no provoca reinicios en
 * bucle. Ningún componente se comporta como si el descifrado estuviera disponible.
 * <p>
 * Disponibilidades independientes: PostgreSQL ({@code db}), Kafka (el consumidor reintenta en su hilo), descifrado
 * ({@code invitationDecryption}) y, en el futuro, SMTP.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InvitationDecryptionProperties.class)
public class InvitationDecryptionConfiguration {

    private static final Logger log = LoggerFactory.getLogger(InvitationDecryptionConfiguration.class);

    @Bean
    public ConfiguredDecryptionKeyProvider decryptionKeyProvider(InvitationDecryptionProperties properties) {
        var provider = ConfiguredDecryptionKeyProvider.from(properties);
        switch (provider.state()) {
            case DISABLED -> log.info("Descifrado de invitaciones deshabilitado");
            case AVAILABLE -> log.info("Descifrado de invitaciones disponible: keyIds={}", provider.authorizedKeyIds());
            case MISCONFIGURED -> log.error("Descifrado de invitaciones NO disponible por configuración inválida: {}",
                provider.configurationError());
        }
        return provider;
    }

    /** Contribuye como {@code invitationDecryption}: UP disponible, DOWN mal configurado, UNKNOWN deshabilitado. */
    @Bean
    public HealthIndicator invitationDecryptionHealthIndicator(ConfiguredDecryptionKeyProvider provider) {
        return () -> switch (provider.state()) {
            case AVAILABLE -> Health.up().build();
            case MISCONFIGURED -> Health.down().build();
            case DISABLED -> Health.unknown().build();
        };
    }
}
