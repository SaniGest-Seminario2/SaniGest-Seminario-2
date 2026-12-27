package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.It1Draft;
import com.sanigest.contract.billing.v1.Sales607Response;
import com.sanigest.contract.billing.v1.SalesIt1Response;
import com.sanigest.contract.billing.v1.SalesTaxReportFileResponse;
import com.sanigest.contract.billing.v1.SalesTaxReportRequest;
import com.sanigest.contract.billing.v1.SalesTaxReportServiceGrpc;
import com.sanigest.contract.billing.v1.SaveIt1DraftRequest;
import com.sanigest.contract.billing.v1.Voided608Response;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/** Cliente del contrato gRPC de los reportes fiscales de ventas (607, 608 e IT-1); mismas reglas que {@link SaleServiceClient}. No reintenta. */
public class SalesTaxReportServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    /** El 607 admite 65,000 registros: su archivo supera los 4 MiB que gRPC recibe por defecto. */
    private static final int MAX_MESSAGE_BYTES = 16 * 1024 * 1024;

    private final GrpcClient client;
    private final Duration timeout;

    public SalesTaxReportServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void getSales607(SalesTaxReportRequest request, String authorization, StreamObserver<Sales607Response> observer) {
        authenticatedStub(authorization).getSales607(request, observer);
    }

    public void exportSales607(SalesTaxReportRequest request, String authorization, StreamObserver<SalesTaxReportFileResponse> observer) {
        authenticatedStub(authorization).exportSales607(request, observer);
    }

    public void getVoided608(SalesTaxReportRequest request, String authorization, StreamObserver<Voided608Response> observer) {
        authenticatedStub(authorization).getVoided608(request, observer);
    }

    public void exportVoided608(SalesTaxReportRequest request, String authorization, StreamObserver<SalesTaxReportFileResponse> observer) {
        authenticatedStub(authorization).exportVoided608(request, observer);
    }

    public void getSalesIt1(SalesTaxReportRequest request, String authorization, StreamObserver<SalesIt1Response> observer) {
        authenticatedStub(authorization).getSalesIt1(request, observer);
    }

    public void saveIt1Draft(SaveIt1DraftRequest request, String authorization, StreamObserver<It1Draft> observer) {
        authenticatedStub(authorization).saveIt1Draft(request, observer);
    }

    private SalesTaxReportServiceGrpc.SalesTaxReportServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(SalesTaxReportServiceGrpc.newStub(client.channel()), timeout)
            .withMaxInboundMessageSize(MAX_MESSAGE_BYTES)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
