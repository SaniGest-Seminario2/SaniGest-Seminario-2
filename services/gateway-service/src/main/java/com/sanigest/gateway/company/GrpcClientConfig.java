package com.sanigest.gateway.company;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.InsecureChannelCredentials;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class GrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient companyGrpcClient(
        @Value("${company.grpc.target:localhost:50051}")
        String target
    ) {
        return new GrpcClient(
            target,
            InsecureChannelCredentials.create()
        );
    }

    @Bean
    CompanyServiceClient companyServiceClient(
        @Qualifier("companyGrpcClient")
        GrpcClient client,

        @Value("${company.grpc.timeout:10s}")
        Duration timeout
    ) {
        return new CompanyServiceClient(client, timeout);
    }
}