package com.sanigest.grpc.analytics;

import com.sanigest.contract.analytics.v1.AlertsRequest;
import com.sanigest.contract.analytics.v1.AlertsResponse;
import com.sanigest.contract.analytics.v1.AnalyticsRangeRequest;
import com.sanigest.contract.analytics.v1.AnalyticsServiceGrpc;
import com.sanigest.contract.analytics.v1.DailyPurchasesResponse;
import com.sanigest.contract.analytics.v1.DailySalesResponse;
import com.sanigest.contract.analytics.v1.IncomeStatementResponse;
import com.sanigest.contract.analytics.v1.SalesProjectionRequest;
import com.sanigest.contract.analytics.v1.SalesProjectionResponse;
import com.sanigest.contract.analytics.v1.SummaryResponse;
import com.sanigest.contract.analytics.v1.TopProductsRequest;
import com.sanigest.contract.analytics.v1.TopProductsResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de analítica (analytics-service). El canal pertenece al llamador; cada llamada
 * lleva el deadline configurado, el header {@code authorization} del usuario y el identificador de correlación. Solo
 * lecturas: seguras de reintentar, pero este cliente no reintenta.
 */
public class AnalyticsServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public AnalyticsServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void getSummary(AnalyticsRangeRequest request, String authorization,
            StreamObserver<SummaryResponse> observer) {
        stub(authorization).getSummary(request, observer);
    }

    public void getDailySales(AnalyticsRangeRequest request, String authorization,
            StreamObserver<DailySalesResponse> observer) {
        stub(authorization).getDailySales(request, observer);
    }

    public void getDailyPurchases(AnalyticsRangeRequest request, String authorization,
            StreamObserver<DailyPurchasesResponse> observer) {
        stub(authorization).getDailyPurchases(request, observer);
    }

    public void getTopProducts(TopProductsRequest request, String authorization,
            StreamObserver<TopProductsResponse> observer) {
        stub(authorization).getTopProducts(request, observer);
    }

    public void getIncomeStatement(AnalyticsRangeRequest request, String authorization,
            StreamObserver<IncomeStatementResponse> observer) {
        stub(authorization).getIncomeStatement(request, observer);
    }

    public void getSalesProjection(SalesProjectionRequest request, String authorization,
            StreamObserver<SalesProjectionResponse> observer) {
        stub(authorization).getSalesProjection(request, observer);
    }

    public void getAlerts(AlertsRequest request, String authorization, StreamObserver<AlertsResponse> observer) {
        stub(authorization).getAlerts(request, observer);
    }

    private AnalyticsServiceGrpc.AnalyticsServiceStub stub(String authorization) {
        return GrpcClient.withTimeout(AnalyticsServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
