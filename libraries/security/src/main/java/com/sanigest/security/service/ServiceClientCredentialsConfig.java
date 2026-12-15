package com.sanigest.security.service;

import com.sanigest.security.grpc.tls.GrpcTlsProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Credencial de servicio saliente compartida por todos los canales gRPC de un servicio llamador: un único
 * {@link ServiceTokenProvider} (una caché y un single-flight por servicio) y su interceptor. Se importa explícitamente
 * desde la configuración de clientes gRPC de cada servicio.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({ServiceClientProperties.class, GrpcTlsProperties.class})
public class ServiceClientCredentialsConfig {

    @Bean
    ServiceTokenProvider serviceTokenProvider(ServiceClientProperties properties) {
        return ServiceTokenProvider.create(properties);
    }

    @Bean
    ServiceCredentialsInterceptor serviceCredentialsInterceptor(ServiceTokenProvider tokens) {
        return new ServiceCredentialsInterceptor(tokens);
    }
}
