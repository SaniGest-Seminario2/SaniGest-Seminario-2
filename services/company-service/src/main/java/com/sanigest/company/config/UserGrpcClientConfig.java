package com.sanigest.company.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.service.ServiceClientCredentialsConfig;
import com.sanigest.security.service.ServiceCredentialsInterceptor;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

/**
 * Cliente gRPC hacia User Service. Un único canal por aplicación, cerrado al apagarla. Cada llamada lleva la
 * credencial client credentials de Company Service ({@code x-service-authorization}) y el JWT del usuario.
 * Transporte según {@code sanigest.grpc.tls}.
 */
@Configuration
@Import(ServiceClientCredentialsConfig.class)
public class UserGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient userGrpcClient(
        @Value("${user.grpc.target:localhost:50052}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    UserServiceClient userServiceClient(
        @Qualifier("userGrpcClient") GrpcClient client,
        @Value("${user.grpc.timeout:10s}") Duration timeout
    ) {
        return new UserServiceClient(client, timeout);
    }
}
