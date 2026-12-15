package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.customer.CustomerServiceClient;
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
 * Canal gRPC hacia Customer Service. Cada llamada lleva la credencial client credentials del Gateway (su token incluye
 * la audiencia {@code sanigest-customer-service}) y el header {@code authorization} original del usuario. El canal
 * conecta bajo demanda: una caída de Customer Service no impide arrancar al Gateway.
 */
@Configuration
public class CustomerGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient customerGrpcClient(
        @Value("${customer.grpc.target:localhost:50053}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    CustomerServiceClient customerServiceClient(
        @Qualifier("customerGrpcClient") GrpcClient client,
        @Value("${customer.grpc.timeout:10s}") Duration timeout
    ) {
        return new CustomerServiceClient(client, timeout);
    }
}
