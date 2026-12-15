package com.sanigest.company.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.user.UserServiceClient;

import io.grpc.InsecureChannelCredentials;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Cliente gRPC hacia User Service. Un único canal por aplicación, cerrado al apagarla.
 * Transporte sin TLS: solo para la red interna de desarrollo local.
 */
@Configuration
public class UserGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient userGrpcClient(
        @Value("${user.grpc.target:localhost:50052}") String target
    ) {
        return new GrpcClient(target, InsecureChannelCredentials.create());
    }

    @Bean
    UserServiceClient userServiceClient(
        @Qualifier("userGrpcClient") GrpcClient client,
        @Value("${user.grpc.timeout:10s}") Duration timeout
    ) {
        return new UserServiceClient(client, timeout);
    }
}
