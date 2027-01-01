package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.assistant.AssistantServiceClient;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.identity.ServiceCredentialsInterceptor;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * gRPC channel to Assistant Service (chat). Each call carries the Gateway's client credentials (its token
 * includes the audience {@code sanigest-assistant-service}) and the user's original {@code authorization}
 * header. The channel connects on demand: Assistant Service being down does not prevent the Gateway from
 * starting.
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
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    @Bean
    AssistantServiceClient assistantServiceClient(
        @Qualifier("assistantGrpcClient") GrpcClient client,
        @Value("${assistant.grpc.timeout:65s}") Duration timeout
    ) {
        return new AssistantServiceClient(client, timeout);
    }
}
