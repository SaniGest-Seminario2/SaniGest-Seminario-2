package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.analytics.AnalyticsServiceClient;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.service.ServiceCredentialsInterceptor;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Canal gRPC hacia Analytics Service (dashboard). Cada llamada lleva la credencial client credentials del Gateway (su
 * token incluye la audiencia {@code sanigest-analytics-service}) y el header {@code authorization} original del
 * usuario. El canal conecta bajo demanda: una caída de Analytics Service no impide arrancar al Gateway.
 */
@Configuration
public class AnalyticsGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient analyticsGrpcClient(
        @Value("${analytics.grpc.target:localhost:50057}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    AnalyticsServiceClient analyticsServiceClient(
        @Qualifier("analyticsGrpcClient") GrpcClient client,
        @Value("${analytics.grpc.timeout:10s}") Duration timeout
    ) {
        return new AnalyticsServiceClient(client, timeout);
    }
}
