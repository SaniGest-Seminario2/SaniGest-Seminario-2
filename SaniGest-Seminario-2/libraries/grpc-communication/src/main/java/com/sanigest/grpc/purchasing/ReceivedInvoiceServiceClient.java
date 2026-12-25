package com.sanigest.grpc.purchasing;

import com.sanigest.contract.purchasing.v1.GetReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesRequest;
import com.sanigest.contract.purchasing.v1.ListReceivedInvoicesResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceResponse;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceServiceGrpc;
import com.sanigest.contract.purchasing.v1.RespondReceivedInvoiceRequest;
import com.sanigest.contract.purchasing.v1.SimulateReceivedInvoiceRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/** Cliente del contrato gRPC de facturas electrónicas recibidas; mismas reglas que {@link PayableServiceClient}. No reintenta. */
public class ReceivedInvoiceServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public ReceivedInvoiceServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void listReceivedInvoices(ListReceivedInvoicesRequest request, String authorization,
            StreamObserver<ListReceivedInvoicesResponse> observer) {
        authenticatedStub(authorization).listReceivedInvoices(request, observer);
    }

    public void getReceivedInvoice(GetReceivedInvoiceRequest request, String authorization,
            StreamObserver<ReceivedInvoiceResponse> observer) {
        authenticatedStub(authorization).getReceivedInvoice(request, observer);
    }

    public void respondReceivedInvoice(RespondReceivedInvoiceRequest request, String authorization,
            StreamObserver<ReceivedInvoiceResponse> observer) {
        authenticatedStub(authorization).respondReceivedInvoice(request, observer);
    }

    public void simulateReceivedInvoice(SimulateReceivedInvoiceRequest request, String authorization,
            StreamObserver<ReceivedInvoiceResponse> observer) {
        authenticatedStub(authorization).simulateReceivedInvoice(request, observer);
    }

    private ReceivedInvoiceServiceGrpc.ReceivedInvoiceServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(ReceivedInvoiceServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
