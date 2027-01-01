package com.sanigest.catalog.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.company.CompanyServiceClient;
import com.sanigest.grpc.purchasing.SupplierServiceClient;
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
 * Outgoing gRPC channels: User Service (actor identity), Company Service (authorization with
 * {@code CheckPermissions}), Purchasing Service (main supplier, and purchases that mention an item) and Billing Service (sales that
 * mention it). One per target, closed on shutdown. Each call
 * carries Catalog Service's client credentials ({@code x-service-authorization}) and the user's JWT. Mandatory
 * deadline; no retries.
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
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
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
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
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
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    /** Short deadline: the supplier's name is supplementary and must not use up the gateway's. */
    @Bean
    SupplierServiceClient supplierServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:3s}") Duration timeout
    ) {
        return new SupplierServiceClient(client, timeout);
    }

    @Bean
    com.sanigest.grpc.purchasing.ProductUsageServiceClient purchaseUsageServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:3s}") Duration timeout
    ) {
        return new com.sanigest.grpc.purchasing.ProductUsageServiceClient(client, timeout);
    }

    @Bean(destroyMethod = "close")
    GrpcClient billingGrpcClient(
        @Value("${billing.grpc.target:localhost:50056}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    @Bean
    com.sanigest.grpc.billing.ProductUsageServiceClient saleUsageServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:3s}") Duration timeout
    ) {
        return new com.sanigest.grpc.billing.ProductUsageServiceClient(client, timeout);
    }
}
