package com.sanigest.gateway.config;

import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.billing.CashSessionServiceClient;
import com.sanigest.grpc.billing.InvoiceServiceClient;
import com.sanigest.grpc.billing.MovementServiceClient;
import com.sanigest.grpc.billing.ReconciliationServiceClient;
import com.sanigest.grpc.billing.PlatformUsageServiceClient;
import com.sanigest.grpc.billing.QuoteServiceClient;
import com.sanigest.grpc.billing.ReceivableServiceClient;
import com.sanigest.grpc.billing.RecurringInvoiceServiceClient;
import com.sanigest.grpc.billing.SaleServiceClient;
import com.sanigest.grpc.billing.SalesTaxReportServiceClient;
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
 * Canal gRPC hacia Billing Service (facturas, ventas, cuentas por cobrar, cobros, caja e ingresos y
 * egresos). Cada llamada lleva la credencial client credentials del Gateway (su token incluye la audiencia {@code sanigest-billing-service}) y el header {@code authorization} original del usuario.
 * El canal conecta bajo demanda: una caída de Billing Service no impide arrancar al Gateway.
 */
@Configuration
public class BillingGrpcClientConfig {

    @Bean(destroyMethod = "close")
    GrpcClient billingGrpcClient(
        @Value("${billing.grpc.target:localhost:50056}") String target,
        GrpcTlsProperties tls,
        Environment environment,
        ServiceCredentialsInterceptor serviceCredentials
    ) {
        GrpcTransportCredentials.requireSecureOutsideDevelopment(tls, environment);
        return new GrpcClient(target, GrpcTransportCredentials.channel(tls), serviceCredentials);
    }

    @Bean
    InvoiceServiceClient invoiceServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new InvoiceServiceClient(client, timeout);
    }

    @Bean
    ReceivableServiceClient receivableServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new ReceivableServiceClient(client, timeout);
    }

    @Bean
    SaleServiceClient saleServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new SaleServiceClient(client, timeout);
    }

    @Bean
    QuoteServiceClient quoteServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new QuoteServiceClient(client, timeout);
    }

    @Bean
    RecurringInvoiceServiceClient recurringInvoiceServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new RecurringInvoiceServiceClient(client, timeout);
    }

    @Bean
    CashSessionServiceClient cashSessionServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new CashSessionServiceClient(client, timeout);
    }

    @Bean
    MovementServiceClient movementServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new MovementServiceClient(client, timeout);
    }

    @Bean
    ReconciliationServiceClient reconciliationServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new ReconciliationServiceClient(client, timeout);
    }

    @Bean
    SalesTaxReportServiceClient salesTaxReportServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new SalesTaxReportServiceClient(client, timeout);
    }

    @Bean
    PlatformUsageServiceClient platformUsageServiceClient(
        @Qualifier("billingGrpcClient") GrpcClient client,
        @Value("${billing.grpc.timeout:10s}") Duration timeout
    ) {
        return new PlatformUsageServiceClient(client, timeout);
    }
}
