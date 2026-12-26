package com.sanigest.grpc.purchasing;

import com.sanigest.contract.purchasing.v1.CreatePurchaseRequest;
import com.sanigest.contract.purchasing.v1.GetPurchaseRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesRequest;
import com.sanigest.contract.purchasing.v1.ListPurchasesResponse;
import com.sanigest.contract.purchasing.v1.ListReceptionsRequest;
import com.sanigest.contract.purchasing.v1.ListSupplierNotesRequest;
import com.sanigest.contract.purchasing.v1.PurchaseReceptions;
import com.sanigest.contract.purchasing.v1.PurchaseResponse;
import com.sanigest.contract.purchasing.v1.PurchaseServiceGrpc;
import com.sanigest.contract.purchasing.v1.RegisterReceptionRequest;
import com.sanigest.contract.purchasing.v1.RegisterReceptionResponse;
import com.sanigest.contract.purchasing.v1.RegisterSupplierNoteRequest;
import com.sanigest.contract.purchasing.v1.SupplierNote;
import com.sanigest.contract.purchasing.v1.SupplierNotes;
import com.sanigest.contract.purchasing.v1.UpdatePurchaseRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de compras y gastos (purchasing-service). El canal pertenece al llamador; cada
 * llamada lleva el deadline configurado, el header {@code authorization} del usuario y el identificador de correlación.
 * <p>
 * No reintenta. El alta es idempotente por {@code idempotency_key}: un reintento <b>manual</b> con la misma clave tras
 * un {@code DEADLINE_EXCEEDED} devuelve el registro ya creado. Repetir una edición con la misma versión recibe
 * {@code ALREADY_EXISTS}.
 */
public class PurchaseServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public PurchaseServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Lectura. {@code request} puede llevar texto de búsqueda: no se registra aquí. */
    public void listPurchases(ListPurchasesRequest request, String authorization,
            StreamObserver<ListPurchasesResponse> observer) {
        authenticatedStub(authorization).listPurchases(request, observer);
    }

    /** Lectura de la ficha. */
    public void getPurchase(GetPurchaseRequest request, String authorization,
            StreamObserver<PurchaseResponse> observer) {
        authenticatedStub(authorization).getPurchase(request, observer);
    }

    /** Escritura idempotente por clave: nunca se reintenta automáticamente. */
    public void createPurchase(CreatePurchaseRequest request, String authorization,
            StreamObserver<PurchaseResponse> observer) {
        authenticatedStub(authorization).createPurchase(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. */
    public void updatePurchase(UpdatePurchaseRequest request, String authorization,
            StreamObserver<PurchaseResponse> observer) {
        authenticatedStub(authorization).updatePurchase(request, observer);
    }

    /** Lectura de las recepciones de una compra. */
    public void listReceptions(ListReceptionsRequest request, String authorization,
            StreamObserver<PurchaseReceptions> observer) {
        authenticatedStub(authorization).listReceptions(request, observer);
    }

    /** Escritura idempotente por clave: nunca se reintenta automáticamente. */
    public void registerReception(RegisterReceptionRequest request, String authorization,
            StreamObserver<RegisterReceptionResponse> observer) {
        authenticatedStub(authorization).registerReception(request, observer);
    }

    /** Lectura de las notas de crédito y débito del proveedor sobre un registro. */
    public void listSupplierNotes(ListSupplierNotesRequest request, String authorization,
            StreamObserver<SupplierNotes> observer) {
        authenticatedStub(authorization).listSupplierNotes(request, observer);
    }

    /** Escritura idempotente por clave: nunca se reintenta automáticamente. */
    public void registerSupplierNote(RegisterSupplierNoteRequest request, String authorization,
            StreamObserver<SupplierNote> observer) {
        authenticatedStub(authorization).registerSupplierNote(request, observer);
    }

    private PurchaseServiceGrpc.PurchaseServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(PurchaseServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
