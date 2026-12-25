package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.CountIssuedInvoicesRequest;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesResponse;
import com.sanigest.contract.billing.v1.PlatformUsageServiceGrpc;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente del consumo de facturas para el panel de plataforma (billing-service). El canal pertenece al llamador; cada llamada lleva el
 * deadline configurado, el header {@code authorization} del usuario y el identificador de correlación. No reintenta.
 */
public class PlatformUsageServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public PlatformUsageServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void countIssuedInvoices(CountIssuedInvoicesRequest request, String authorization,
            StreamObserver<CountIssuedInvoicesResponse> observer) {
        authenticatedStub(authorization).countIssuedInvoices(request, observer);
    }

    private PlatformUsageServiceGrpc.PlatformUsageServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(PlatformUsageServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
