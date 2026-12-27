package com.sanigest.grpc.purchasing;

import com.sanigest.contract.purchasing.v1.PurchaseTaxReportServiceGrpc;
import com.sanigest.contract.purchasing.v1.Purchases606FileResponse;
import com.sanigest.contract.purchasing.v1.Purchases606Request;
import com.sanigest.contract.purchasing.v1.Purchases606Response;
import com.sanigest.contract.purchasing.v1.PurchasesIt1Response;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/** Cliente del contrato gRPC de los reportes fiscales de compras (606 e IT-1); mismas reglas que {@link PayableServiceClient}. No reintenta. */
public class PurchaseTaxReportServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public PurchaseTaxReportServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void getPurchases606(Purchases606Request request, String authorization,
            StreamObserver<Purchases606Response> observer) {
        authenticatedStub(authorization).getPurchases606(request, observer);
    }

    public void exportPurchases606(Purchases606Request request, String authorization,
            StreamObserver<Purchases606FileResponse> observer) {
        authenticatedStub(authorization).exportPurchases606(request, observer);
    }

    public void getPurchasesIt1(Purchases606Request request, String authorization,
            StreamObserver<PurchasesIt1Response> observer) {
        authenticatedStub(authorization).getPurchasesIt1(request, observer);
    }

    private PurchaseTaxReportServiceGrpc.PurchaseTaxReportServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(PurchaseTaxReportServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
