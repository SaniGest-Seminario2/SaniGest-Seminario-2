package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.company.PlatformServiceClient;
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
 * Canal gRPC hacia Company Service. Cada llamada lleva la credencial client credentials del Gateway
 * ({@code x-service-authorization}) y el header {@code authorization} original del usuario, sin modificar.
 * Transporte según {@code sanigest.grpc.tls}.
 */
@Configuration
@Import(ServiceClientCredentialsConfig.class)
public class GrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient companyGrpcClient(
        @Value("${company.grpc.target:localhost:50051}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    CompanyServiceClient companyServiceClient(
        @Qualifier("companyGrpcClient") GrpcClient client,
        @Value("${company.grpc.timeout:10s}") Duration timeout
    ) {
        return new CompanyServiceClient(client, timeout);
    }

    @Bean
    PlatformServiceClient platformServiceClient(
        @Qualifier("companyGrpcClient") GrpcClient client,
        @Value("${company.grpc.timeout:10s}") Duration timeout
    ) {
        return new PlatformServiceClient(client, timeout);
    }
}
