package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.ChangeQuoteStatusRequest;
import com.sanigest.contract.billing.v1.ConvertQuoteRequest;
import com.sanigest.contract.billing.v1.CreateQuoteRequest;
import com.sanigest.contract.billing.v1.GetQuoteRequest;
import com.sanigest.contract.billing.v1.ListQuotesRequest;
import com.sanigest.contract.billing.v1.ListQuotesResponse;
import com.sanigest.contract.billing.v1.QuoteResponse;
import com.sanigest.contract.billing.v1.QuoteServiceGrpc;
import com.sanigest.contract.billing.v1.UpdateQuoteRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de cotizaciones (billing-service). El canal pertenece al llamador; cada llamada
 * lleva el deadline configurado, el header {@code authorization} del usuario y el identificador de correlación. No
 * reintenta.
 */
public class QuoteServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public QuoteServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Las solicitudes pueden llevar datos del cliente o texto de búsqueda: no se registran aquí. */
    public void listQuotes(ListQuotesRequest request, String authorization, StreamObserver<ListQuotesResponse> observer) {
        authenticatedStub(authorization).listQuotes(request, observer);
    }

    public void getQuote(GetQuoteRequest request, String authorization, StreamObserver<QuoteResponse> observer) {
        authenticatedStub(authorization).getQuote(request, observer);
    }

    public void createQuote(CreateQuoteRequest request, String authorization, StreamObserver<QuoteResponse> observer) {
        authenticatedStub(authorization).createQuote(request, observer);
    }

    public void updateQuote(UpdateQuoteRequest request, String authorization, StreamObserver<QuoteResponse> observer) {
        authenticatedStub(authorization).updateQuote(request, observer);
    }

    public void changeQuoteStatus(ChangeQuoteStatusRequest request, String authorization, StreamObserver<QuoteResponse> observer) {
        authenticatedStub(authorization).changeQuoteStatus(request, observer);
    }

    public void convertQuote(ConvertQuoteRequest request, String authorization, StreamObserver<QuoteResponse> observer) {
        authenticatedStub(authorization).convertQuote(request, observer);
    }

    private QuoteServiceGrpc.QuoteServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(QuoteServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
