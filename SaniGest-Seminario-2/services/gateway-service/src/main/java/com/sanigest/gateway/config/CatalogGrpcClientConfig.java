package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.PriceListServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.identity.ServiceCredentialsInterceptor;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * gRPC channel to Catalog Service (products and services). Each call carries the Gateway's client credentials (its token includes the
 * audience {@code sanigest-catalog-service}) and the user's original {@code authorization} header. The channel connects on demand: Catalog
 * Service being down does not prevent the Gateway from starting.
 */
@Configuration
public class CatalogGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient catalogGrpcClient(
        @Value("${catalog.grpc.target:localhost:50055}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    @Bean
    ProductServiceClient productServiceClient(
        @Qualifier("catalogGrpcClient") GrpcClient client,
        @Value("${catalog.grpc.timeout:10s}") Duration timeout
    ) {
        return new ProductServiceClient(client, timeout);
    }

    @Bean
    InventoryServiceClient inventoryServiceClient(
        @Qualifier("catalogGrpcClient") GrpcClient client,
        @Value("${catalog.grpc.timeout:10s}") Duration timeout
    ) {
        return new InventoryServiceClient(client, timeout);
    }

    @Bean
    PriceListServiceClient priceListServiceClient(
        @Qualifier("catalogGrpcClient") GrpcClient client,
        @Value("${catalog.grpc.timeout:10s}") Duration timeout
    ) {
        return new PriceListServiceClient(client, timeout);
    }
}
