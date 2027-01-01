package com.sanigest.company.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.identity.ServiceClientCredentialsConfig;
import com.sanigest.security.identity.ServiceCredentialsInterceptor;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;

/**
 * gRPC client to User Service. A single channel per application, closed when it shuts down. Each call
 * carries Company Service's client credentials ({@code x-service-authorization}) and the user's JWT.
 * Transport according to {@code sanigest.grpc.tls}.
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
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    @Bean
    UserServiceClient userServiceClient(
        @Qualifier("userGrpcClient") GrpcClient client,
        @Value("${user.grpc.timeout:10s}") Duration timeout
    ) {
        return new UserServiceClient(client, timeout);
    }
}
