package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.assistant.AssistantServiceClient;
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
 * Canal gRPC hacia Assistant Service (chat). Cada llamada lleva la credencial client credentials del Gateway (su
 * token incluye la audiencia {@code sanigest-assistant-service}) y el header {@code authorization} original del
 * usuario. El canal conecta bajo demanda: una caída de Assistant Service no impide arrancar al Gateway.
 */
@Configuration
public class AssistantGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient assistantGrpcClient(
        @Value("${assistant.grpc.target:localhost:50058}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    AssistantServiceClient assistantServiceClient(
        @Qualifier("assistantGrpcClient") GrpcClient client,
        @Value("${assistant.grpc.timeout:65s}") Duration timeout
    ) {
        return new AssistantServiceClient(client, timeout);
    }
}
