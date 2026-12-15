package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.user.UserServiceClient;

import io.grpc.InsecureChannelCredentials;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class UserGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient userGrpcClient(
        @Value("${user.grpc.target:localhost:50052}")
        String target
    ) {
        return new GrpcClient(
            target,
            InsecureChannelCredentials.create()
        );
    }

    @Bean
    UserServiceClient userServiceClient(
        @Qualifier("userGrpcClient")
        GrpcClient client,

        @Value("${user.grpc.timeout:10s}")
        Duration timeout
    ) {
        return new UserServiceClient(client, timeout);
    }
}