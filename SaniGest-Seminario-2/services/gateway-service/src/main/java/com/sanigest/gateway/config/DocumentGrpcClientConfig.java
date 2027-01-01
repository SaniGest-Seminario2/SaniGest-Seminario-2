package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.document.DocumentServiceClient;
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
 * gRPC channel to Document Service (PDF and Excel). Each call carries only the Gateway's client credentials (its token
 * includes the audience {@code sanigest-document-service}), not the user's: the service that owns the data has already
 * checked their permission. The channel connects on demand: Document Service being down does not prevent the Gateway
 * from starting.
 */
@Configuration
public class DocumentGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient documentGrpcClient(
        @Value("${document.grpc.target:localhost:50061}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channelCredentials(tls), serviceCredentials);
    }

    @Bean
    DocumentServiceClient documentServiceClient(
        @Qualifier("documentGrpcClient") GrpcClient client,
        @Value("${document.grpc.timeout:35s}") Duration timeout
    ) {
        return new DocumentServiceClient(client, timeout);
    }
}
