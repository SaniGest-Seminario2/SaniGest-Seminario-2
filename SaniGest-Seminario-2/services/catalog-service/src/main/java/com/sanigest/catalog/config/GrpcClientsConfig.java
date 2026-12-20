package com.sanigest.catalog.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.purchasing.SupplierServiceClient;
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
 * {@code CheckPermissions}) y Purchasing Service (proveedor principal). Uno por destino, cerrados al apagar. Cada
 * llamada lleva la credencial client credentials de Catalog Service ({@code x-service-authorization}) y el JWT del
 * usuario. Deadline obligatorio; sin reintentos.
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
    GrpcClient purchasingGrpcClient(
        @Value("${purchasing.grpc.target:localhost:50054}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    /** Deadline corto: el nombre del proveedor es complementario y no debe agotar el del gateway. */
    @Bean
    SupplierServiceClient supplierServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:3s}") Duration timeout
    ) {
        return new SupplierServiceClient(client, timeout);
    }
}
