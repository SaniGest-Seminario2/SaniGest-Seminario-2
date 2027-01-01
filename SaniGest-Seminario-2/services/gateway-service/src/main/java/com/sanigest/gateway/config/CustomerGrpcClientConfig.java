package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.customer.CustomerServiceClient;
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
 * gRPC channel to Customer Service. Each call carries the Gateway's client credentials (its token includes the
 * audience {@code sanigest-customer-service}) and the user's original {@code authorization} header. The channel
 * connects on demand: Customer Service being down does not prevent the Gateway from starting.
 */
@Configuration
public class CustomerGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient customerGrpcClient(
        @Value("${customer.grpc.target:localhost:50053}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    @Bean
    CustomerServiceClient customerServiceClient(
        @Qualifier("customerGrpcClient") GrpcClient client,
        @Value("${customer.grpc.timeout:10s}") Duration timeout
    ) {
        return new CustomerServiceClient(client, timeout);
    }
}
