package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.ChangeRecurringInvoiceStatusRequest;
import com.sanigest.contract.billing.v1.CreateRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.GetRecurringInvoiceRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesRequest;
import com.sanigest.contract.billing.v1.ListRecurringInvoicesResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceResponse;
import com.sanigest.contract.billing.v1.RecurringInvoiceServiceGrpc;
import com.sanigest.contract.billing.v1.UpdateRecurringInvoiceRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de facturas recurrentes (billing-service). El canal pertenece al llamador; cada
 * llamada lleva el deadline configurado, el header {@code authorization} del usuario y el identificador de correlación.
 * No reintenta.
 */
public class RecurringInvoiceServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public RecurringInvoiceServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Las solicitudes pueden llevar datos del cliente o texto de búsqueda: no se registran aquí. */
    public void listRecurringInvoices(ListRecurringInvoicesRequest request, String authorization,
            StreamObserver<ListRecurringInvoicesResponse> observer) {
        authenticatedStub(authorization).listRecurringInvoices(request, observer);
    }

    public void getRecurringInvoice(GetRecurringInvoiceRequest request, String authorization,
            StreamObserver<RecurringInvoiceResponse> observer) {
        authenticatedStub(authorization).getRecurringInvoice(request, observer);
    }

    public void createRecurringInvoice(CreateRecurringInvoiceRequest request, String authorization,
            StreamObserver<RecurringInvoiceResponse> observer) {
        authenticatedStub(authorization).createRecurringInvoice(request, observer);
    }

    public void updateRecurringInvoice(UpdateRecurringInvoiceRequest request, String authorization,
            StreamObserver<RecurringInvoiceResponse> observer) {
        authenticatedStub(authorization).updateRecurringInvoice(request, observer);
    }

    public void changeRecurringInvoiceStatus(ChangeRecurringInvoiceStatusRequest request, String authorization,
            StreamObserver<RecurringInvoiceResponse> observer) {
        authenticatedStub(authorization).changeRecurringInvoiceStatus(request, observer);
    }

    private RecurringInvoiceServiceGrpc.RecurringInvoiceServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(RecurringInvoiceServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
