package com.sanigest.purchasing.grpc;

import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.identity.ServiceAuthenticationInterceptor;
import com.sanigest.security.identity.ServiceAuthenticationProperties;
import com.sanigest.security.identity.ServiceJwtDecoders;

import io.grpc.ServerInterceptors;

import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Purchasing Service's gRPC server. All its operations are <b>delegated</b>: they require the calling service's
 * identity (client credentials token, {@code sanigest.security.service-auth} matrix) and the user's (JWT with
 * {@code aud=sanigest-api}). Transport according to {@code sanigest.grpc.tls}.
 */
@Configuration
@EnableConfigurationProperties({ServiceAuthenticationProperties.class, GrpcTlsProperties.class})
public class GrpcServerConfig {

    @Bean
    GrpcAuthenticationInterceptor grpcAuthenticationInterceptor(
        JwtDecoder decoder
    ) {
        return new GrpcAuthenticationInterceptor(decoder);
    }

    @Bean
    ServiceAuthenticationInterceptor serviceAuthenticationInterceptor(
        ServiceAuthenticationProperties properties,
        @Value("${spring.security.oauth2.resourceserver.jwt.jwk-set-uri}") String jwkSetUri,
        @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}") String issuer
    ) {
        return new ServiceAuthenticationInterceptor(
            ServiceJwtDecoders.fromJwkSetUri(jwkSetUri, issuer, properties.audience()), properties);
    }

    @Bean(destroyMethod = "close")
    GrpcServer grpcServer(
        @Value("${purchasing.grpc.port:50054}") int port,
        SupplierGrpcService suppliers,
        PurchaseGrpcService purchases,
        PayableGrpcService payables,
        ReceivedInvoiceGrpcService receivedInvoices,
        TaxReportGrpcService taxReports,
        ProductUsageGrpcService productUsage,
        GrpcAuthenticationInterceptor auth,
        ServiceAuthenticationInterceptor serviceAuth,
        GrpcTlsProperties tls,
        Environment environment
    ) throws IOException {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);

        GrpcServer server = new GrpcServer(
            port,
            GrpcTransportCredentials.serverCredentials(tls),
            // The last interceptor runs first: correlation, then calling service, then user.
            ServerInterceptors.intercept(suppliers, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(purchases, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(payables, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(receivedInvoices, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(taxReports, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(productUsage, auth, serviceAuth, CorrelationId.serverInterceptor())
        );

        try {
            server.start();
            return server;

        } catch (IOException | RuntimeException | Error throwable) {
            server.close();
            throw throwable;
        }
    }
}
