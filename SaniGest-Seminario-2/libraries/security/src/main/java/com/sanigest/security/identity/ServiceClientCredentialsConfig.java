package com.sanigest.security.identity;

import com.sanigest.security.grpc.tls.GrpcTlsProperties;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Outgoing service credential shared by all the gRPC channels of a calling service: a single
 * {@link ServiceTokenProvider} (one cache and one single-flight per service) and its interceptor. It is imported
 * explicitly from each service's gRPC client configuration.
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
