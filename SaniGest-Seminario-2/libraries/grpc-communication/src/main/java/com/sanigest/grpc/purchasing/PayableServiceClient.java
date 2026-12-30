package com.sanigest.grpc.purchasing;

import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableRequest;
import com.sanigest.contract.purchasing.v1.DeleteOpeningPayableResponse;
import com.sanigest.contract.purchasing.v1.GetPayableRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesRequest;
import com.sanigest.contract.purchasing.v1.ImportOpeningPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesBySupplierResponse;
import com.sanigest.contract.purchasing.v1.ListPayablesRequest;
import com.sanigest.contract.purchasing.v1.ListPayablesResponse;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesRequest;
import com.sanigest.contract.purchasing.v1.ListWithholdingRatesResponse;
import com.sanigest.contract.purchasing.v1.PayableResponse;
import com.sanigest.contract.purchasing.v1.PayableServiceGrpc;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentRequest;
import com.sanigest.contract.purchasing.v1.RegisterSupplierPaymentResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of the accounts payable and supplier payments gRPC contract (purchasing-service). The channel belongs to the
 * caller; each call carries the configured deadline, the user's {@code authorization} header and the correlation identifier.
 * <p>
 * It does not retry. A payment is idempotent by {@code idempotency_key}: a <b>manual</b> retry with the same key after a
 * {@code DEADLINE_EXCEEDED} returns the payment already recorded, without duplicating it.
 */
public class PayableServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public PayableServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Read. {@code request} may carry search text: it is not logged here. */
    public void listPayables(ListPayablesRequest request, String authorization,
            StreamObserver<ListPayablesResponse> observer) {
        authenticatedStub(authorization).listPayables(request, observer);
    }

    /** Reads the aging of balances per supplier. */
    public void listPayablesBySupplier(ListPayablesBySupplierRequest request, String authorization,
            StreamObserver<ListPayablesBySupplierResponse> observer) {
        authenticatedStub(authorization).listPayablesBySupplier(request, observer);
    }

    /** Reads the record with the payment history. */
    public void getPayable(GetPayableRequest request, String authorization,
            StreamObserver<PayableResponse> observer) {
        authenticatedStub(authorization).getPayable(request, observer);
    }

    /** Reads the withholding rates. */
    public void listWithholdingRates(ListWithholdingRatesRequest request, String authorization,
            StreamObserver<ListWithholdingRatesResponse> observer) {
        authenticatedStub(authorization).listWithholdingRates(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void registerSupplierPayment(RegisterSupplierPaymentRequest request, String authorization,
            StreamObserver<RegisterSupplierPaymentResponse> observer) {
        authenticatedStub(authorization).registerSupplierPayment(request, observer);
    }

    /** Write: it is never retried automatically. {@code request} is SENSITIVE and is not logged here. */
    public void importOpeningPayables(ImportOpeningPayablesRequest request, String authorization,
            StreamObserver<ImportOpeningPayablesResponse> observer) {
        authenticatedStub(authorization).importOpeningPayables(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void deleteOpeningPayable(DeleteOpeningPayableRequest request, String authorization,
            StreamObserver<DeleteOpeningPayableResponse> observer) {
        authenticatedStub(authorization).deleteOpeningPayable(request, observer);
    }

    private PayableServiceGrpc.PayableServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(PayableServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
