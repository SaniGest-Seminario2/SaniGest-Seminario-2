package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.CashSessionDetailResponse;
import com.sanigest.contract.billing.v1.CashSessionResponse;
import com.sanigest.contract.billing.v1.CashSessionServiceGrpc;
import com.sanigest.contract.billing.v1.CloseSessionRequest;
import com.sanigest.contract.billing.v1.ExtendSessionRequest;
import com.sanigest.contract.billing.v1.GetCurrentSessionRequest;
import com.sanigest.contract.billing.v1.GetSessionRequest;
import com.sanigest.contract.billing.v1.ListSessionsRequest;
import com.sanigest.contract.billing.v1.ListSessionsResponse;
import com.sanigest.contract.billing.v1.OpenSessionRequest;
import com.sanigest.contract.billing.v1.RegisterCollectionRequest;
import com.sanigest.contract.billing.v1.RegisterCollectionResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of the cash register gRPC contract (billing-service). The channel belongs to the caller; each call
 * carries the configured deadline, the user's {@code authorization} header and the correlation identifier.
 * <p>
 * It does not retry. Opening, closing and collecting are idempotent by {@code idempotency_key}: a <b>manual</b> retry
 * with the same key after a {@code DEADLINE_EXCEEDED} returns the result already recorded, without duplicating it.
 */
public class CashSessionServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public CashSessionServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void getCurrentSession(GetCurrentSessionRequest request, String authorization,
            StreamObserver<CashSessionResponse> observer) {
        stub(authorization).getCurrentSession(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void openSession(OpenSessionRequest request, String authorization, StreamObserver<CashSessionResponse> observer) {
        stub(authorization).openSession(request, observer);
    }

    /** No key: the version prevents applying it twice. It is never retried automatically. */
    public void extendSession(ExtendSessionRequest request, String authorization,
            StreamObserver<CashSessionResponse> observer) {
        stub(authorization).extendSession(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void closeSession(CloseSessionRequest request, String authorization,
            StreamObserver<CashSessionResponse> observer) {
        stub(authorization).closeSession(request, observer);
    }

    public void getSession(GetSessionRequest request, String authorization,
            StreamObserver<CashSessionDetailResponse> observer) {
        stub(authorization).getSession(request, observer);
    }

    public void listSessions(ListSessionsRequest request, String authorization,
            StreamObserver<ListSessionsResponse> observer) {
        stub(authorization).listSessions(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void registerCollection(RegisterCollectionRequest request, String authorization,
            StreamObserver<RegisterCollectionResponse> observer) {
        stub(authorization).registerCollection(request, observer);
    }

    private CashSessionServiceGrpc.CashSessionServiceStub stub(String authorization) {
        return GrpcClient.withTimeout(CashSessionServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
