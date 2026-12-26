package com.sanigest.billing.grpc;

import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.service.ServiceAuthenticationInterceptor;
import com.sanigest.security.service.ServiceAuthenticationProperties;
import com.sanigest.security.service.ServiceJwtDecoders;

import io.grpc.ServerInterceptors;

import java.io.IOException;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Servidor gRPC de Billing Service. Todas sus operaciones son <b>delegadas</b>: exigen la identidad del servicio que
 * llama (token client credentials, matriz {@code sanigest.security.service-auth}) y la del usuario (JWT con
 * {@code aud=sanigest-api}). Transporte según {@code sanigest.grpc.tls}.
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
        @Value("${billing.grpc.port:50056}") int port,
        InvoiceGrpcService invoices,
        ReceivableGrpcService receivables,
        SaleGrpcService sales,
        CashSessionGrpcService cash,
        MovementGrpcService movements,
        PlatformUsageGrpcService platformUsage,
        TaxReportGrpcService taxReports,
        QuoteGrpcService quotes,
        RecurringInvoiceGrpcService recurring,
        ReconciliationGrpcService reconciliations,
        GrpcAuthenticationInterceptor auth,
        ServiceAuthenticationInterceptor serviceAuth,
        GrpcTlsProperties tls,
        Environment environment
    ) throws IOException {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);

        GrpcServer server = new GrpcServer(
            port,
            GrpcTransportCredentials.server(tls),
            // Los soportes de los movimientos llegan a 5 MB.
            MovementServiceClient.MAX_FILE_MESSAGE_BYTES,
            // El último interceptor se ejecuta primero: correlación, luego servicio llamador, luego usuario.
            ServerInterceptors.intercept(invoices, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(receivables, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(sales, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(cash, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(movements, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(platformUsage, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(taxReports, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(quotes, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(recurring, auth, serviceAuth, CorrelationId.serverInterceptor()),
            ServerInterceptors.intercept(reconciliations, auth, serviceAuth, CorrelationId.serverInterceptor())
        );

        try {
            server.start();
            return server;

        } catch (IOException | RuntimeException | Error e) {
            server.close();
            throw e;
        }
    }
}
