package com.sanigest.billing.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.grpc.company.CompanyAutomationClient;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.customer.CustomerAutomationClient;
import com.sanigest.grpc.customer.CustomerServiceClient;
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
 * {@code CheckPermissions}), Catalog Service (productos y servicios de las líneas) y Customer Service (cliente de la
 * factura). Uno por destino, cerrados al apagar. Cada llamada lleva la credencial client credentials
 * de Billing Service ({@code x-service-authorization}) y, salvo las de los recordatorios automáticos, el JWT del usuario. Deadline obligatorio; sin reintentos.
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

    /** Sin usuario: solo para los recordatorios automáticos. */
    @Bean
    CompanyAutomationClient companyAutomationClient(
        @Qualifier("companyGrpcClient") GrpcClient client,
        @Value("${company.grpc.timeout:10s}") Duration timeout
    ) {
        return new CompanyAutomationClient(client, timeout);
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

    @Bean(destroyMethod = "close")
    GrpcClient customerGrpcClient(
        @Value("${customer.grpc.target:localhost:50053}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    CustomerServiceClient customerServiceClient(
        @Qualifier("customerGrpcClient") GrpcClient client,
        @Value("${customer.grpc.timeout:3s}") Duration timeout
    ) {
        return new CustomerServiceClient(client, timeout);
    }

    /** Sin usuario: solo para los recordatorios automáticos. */
    @Bean
    CustomerAutomationClient customerAutomationClient(
        @Qualifier("customerGrpcClient") GrpcClient client,
        @Value("${customer.grpc.timeout:3s}") Duration timeout
    ) {
        return new CustomerAutomationClient(client, timeout);
    }
}
