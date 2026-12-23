package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.GetSaleRequest;
import com.sanigest.contract.billing.v1.ListSalesRequest;
import com.sanigest.contract.billing.v1.ListSalesResponse;
import com.sanigest.contract.billing.v1.SaleResponse;
import com.sanigest.contract.billing.v1.SaleServiceGrpc;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de ventas (billing-service). El canal pertenece al llamador; cada llamada lleva
 * el deadline configurado, el header {@code authorization} del usuario y el identificador de correlación. Solo lecturas:
 * seguras de reintentar, pero este cliente no reintenta.
 */
public class SaleServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public SaleServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** {@code request} puede llevar texto de búsqueda: no se registra aquí. */
    public void listSales(ListSalesRequest request, String authorization, StreamObserver<ListSalesResponse> observer) {
        authenticatedStub(authorization).listSales(request, observer);
    }

    public void getSale(GetSaleRequest request, String authorization, StreamObserver<SaleResponse> observer) {
        authenticatedStub(authorization).getSale(request, observer);
    }

    private SaleServiceGrpc.SaleServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(SaleServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
