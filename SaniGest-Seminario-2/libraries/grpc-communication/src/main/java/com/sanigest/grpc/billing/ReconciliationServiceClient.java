package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.GetReconciliationRequest;
import com.sanigest.contract.billing.v1.ImportStatementRequest;
import com.sanigest.contract.billing.v1.ImportStatementResponse;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsRequest;
import com.sanigest.contract.billing.v1.ListUnreconciledMovementsResponse;
import com.sanigest.contract.billing.v1.ReconcileLineRequest;
import com.sanigest.contract.billing.v1.ReconciliationCount;
import com.sanigest.contract.billing.v1.ReconciliationPeriodRequest;
import com.sanigest.contract.billing.v1.ReconciliationResponse;
import com.sanigest.contract.billing.v1.ReconciliationServiceGrpc;
import com.sanigest.contract.billing.v1.StatementLine;
import com.sanigest.contract.billing.v1.UndoReconciliationRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de la conciliación bancaria (billing-service), con las mismas reglas que
 * {@link MovementServiceClient}. No reintenta; repetir una importación no duplica.
 */
public class ReconciliationServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public ReconciliationServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void importStatement(ImportStatementRequest request, String authorization,
            StreamObserver<ImportStatementResponse> observer) {
        stub(authorization).importStatement(request, observer);
    }

    public void getReconciliation(GetReconciliationRequest request, String authorization,
            StreamObserver<ReconciliationResponse> observer) {
        stub(authorization).getReconciliation(request, observer);
    }

    public void listUnreconciledMovements(ListUnreconciledMovementsRequest request, String authorization,
            StreamObserver<ListUnreconciledMovementsResponse> observer) {
        stub(authorization).listUnreconciledMovements(request, observer);
    }

    public void reconcileLine(ReconcileLineRequest request, String authorization, StreamObserver<StatementLine> observer) {
        stub(authorization).reconcileLine(request, observer);
    }

    public void reconcileSuggested(ReconciliationPeriodRequest request, String authorization,
            StreamObserver<ReconciliationCount> observer) {
        stub(authorization).reconcileSuggested(request, observer);
    }

    public void undoReconciliation(UndoReconciliationRequest request, String authorization,
            StreamObserver<StatementLine> observer) {
        stub(authorization).undoReconciliation(request, observer);
    }

    public void deleteStatementLines(ReconciliationPeriodRequest request, String authorization,
            StreamObserver<ReconciliationCount> observer) {
        stub(authorization).deleteStatementLines(request, observer);
    }

    private ReconciliationServiceGrpc.ReconciliationServiceStub stub(String authorization) {
        return GrpcClient.withTimeout(ReconciliationServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
