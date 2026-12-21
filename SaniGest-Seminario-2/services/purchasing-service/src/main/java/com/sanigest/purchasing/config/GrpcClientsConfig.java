package com.sanigest.purchasing.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.grpc.company.CompanyServiceClient;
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
 * Canales gRPC salientes: User Service (identidad del actor), Company Service (autorización con
 * {@code CheckPermissions}) y Catalog Service (productos de las líneas de compra). Uno por destino, cerrados al apagar. Cada llamada lleva la credencial client credentials
 * de Purchasing Service ({@code x-service-authorization}) y el JWT del usuario. Deadline obligatorio; sin reintentos.
 */
@Configuration
@Import(ServiceClientCredentialsConfig.class)
public class GrpcClientsConfig {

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

    @Bean(destroyMethod = "close")
    GrpcClient catalogGrpcClient(
        @Value("${catalog.grpc.target:localhost:50055}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    ProductServiceClient productServiceClient(
        @Qualifier("catalogGrpcClient") GrpcClient client,
        @Value("${catalog.grpc.timeout:3s}") Duration timeout
    ) {
        return new ProductServiceClient(client, timeout);
    }
}
