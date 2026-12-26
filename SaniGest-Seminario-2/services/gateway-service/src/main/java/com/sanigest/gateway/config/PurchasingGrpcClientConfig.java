package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.purchasing.PayableServiceClient;
import com.sanigest.grpc.purchasing.PurchaseServiceClient;
import com.sanigest.grpc.purchasing.PurchaseTaxReportServiceClient;
import com.sanigest.grpc.purchasing.ReceivedInvoiceServiceClient;
import com.sanigest.grpc.purchasing.SupplierServiceClient;
import com.sanigest.security.grpc.tls.GrpcTlsProperties;
import com.sanigest.security.grpc.tls.GrpcTransportCredentials;
import com.sanigest.security.service.ServiceCredentialsInterceptor;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Canal gRPC hacia Purchasing Service (proveedores, compras, gastos y cuentas por pagar). Cada llamada lleva la credencial client credentials del Gateway (su token incluye
 * la audiencia {@code sanigest-purchasing-service}) y el header {@code authorization} original del usuario. El canal
 * conecta bajo demanda: una caída de Purchasing Service no impide arrancar al Gateway.
 */
@Configuration
public class PurchasingGrpcClientConfig {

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

    @Bean
    SupplierServiceClient supplierServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:10s}") Duration timeout
    ) {
        return new SupplierServiceClient(client, timeout);
    }

    @Bean
    PurchaseServiceClient purchaseServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:10s}") Duration timeout
    ) {
        return new PurchaseServiceClient(client, timeout);
    }

    @Bean
    PayableServiceClient payableServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:10s}") Duration timeout
    ) {
        return new PayableServiceClient(client, timeout);
    }

    @Bean
    ReceivedInvoiceServiceClient receivedInvoiceServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:10s}") Duration timeout
    ) {
        return new ReceivedInvoiceServiceClient(client, timeout);
    }

    @Bean
    PurchaseTaxReportServiceClient purchaseTaxReportServiceClient(
        @Qualifier("purchasingGrpcClient") GrpcClient client,
        @Value("${purchasing.grpc.timeout:10s}") Duration timeout
    ) {
        return new PurchaseTaxReportServiceClient(client, timeout);
    }
}
