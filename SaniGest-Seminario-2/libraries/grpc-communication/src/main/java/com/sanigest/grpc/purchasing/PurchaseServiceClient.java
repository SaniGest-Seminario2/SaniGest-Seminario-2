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
 * Reusable client of the purchases and expenses gRPC contract (purchasing-service). The channel belongs to the caller;
 * each call carries the configured deadline, the user's {@code authorization} header and the correlation identifier.
 * <p>
 * It does not retry. Creation is idempotent by {@code idempotency_key}: a <b>manual</b> retry with the same key after a
 * {@code DEADLINE_EXCEEDED} returns the record already created. Repeating an edit with the same version gets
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

    /** Read. {@code request} may carry search text: it is not logged here. */
    public void listPurchases(ListPurchasesRequest request, String authorization,
            StreamObserver<ListPurchasesResponse> observer) {
        authenticatedStub(authorization).listPurchases(request, observer);
    }

    /** Reads the record. */
    public void getPurchase(GetPurchaseRequest request, String authorization,
            StreamObserver<PurchaseResponse> observer) {
        authenticatedStub(authorization).getPurchase(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void createPurchase(CreatePurchaseRequest request, String authorization,
            StreamObserver<PurchaseResponse> observer) {
        authenticatedStub(authorization).createPurchase(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void updatePurchase(UpdatePurchaseRequest request, String authorization,
            StreamObserver<PurchaseResponse> observer) {
        authenticatedStub(authorization).updatePurchase(request, observer);
    }

    /** Reads a purchase's receptions. */
    public void listReceptions(ListReceptionsRequest request, String authorization,
            StreamObserver<PurchaseReceptions> observer) {
        authenticatedStub(authorization).listReceptions(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void registerReception(RegisterReceptionRequest request, String authorization,
            StreamObserver<RegisterReceptionResponse> observer) {
        authenticatedStub(authorization).registerReception(request, observer);
    }

    /** Reads the supplier's credit and debit notes on a record. */
    public void listSupplierNotes(ListSupplierNotesRequest request, String authorization,
            StreamObserver<SupplierNotes> observer) {
        authenticatedStub(authorization).listSupplierNotes(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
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
