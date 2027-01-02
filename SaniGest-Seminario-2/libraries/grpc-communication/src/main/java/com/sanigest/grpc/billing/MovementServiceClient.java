package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.AccountBalance;
import com.sanigest.contract.billing.v1.AttachSupportRequest;
import com.sanigest.contract.billing.v1.CashFlowRequest;
import com.sanigest.contract.billing.v1.CashFlowResponse;
import com.sanigest.contract.billing.v1.CreateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.ExportMovementsRequest;
import com.sanigest.contract.billing.v1.GetMovementRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesResponse;
import com.sanigest.contract.billing.v1.ListMoneyAccountsRequest;
import com.sanigest.contract.billing.v1.ListMoneyAccountsResponse;
import com.sanigest.contract.billing.v1.ListMovementsRequest;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.MoneyAccount;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementExport;
import com.sanigest.contract.billing.v1.MovementServiceGrpc;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.SupportFile;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.VoidMovementRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of the income and expenses gRPC contract (billing-service). The channel belongs to the caller; each
 * call carries the configured deadline, the user's {@code authorization} header and the correlation identifier.
 * <p>
 * It does not retry. Recording is idempotent by {@code idempotency_key}: a <b>manual</b> retry with the same key after
 * a {@code DEADLINE_EXCEEDED} returns the movement already recorded, without duplicating it.
 */
public class MovementServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    /** A 5 MB file with its data; gRPC's default limit is 4 MB. The server uses it too. */
    public static final int MAX_FILE_MESSAGE_BYTES = 6 * 1024 * 1024;

    private final GrpcClient client;
    private final Duration timeout;

    public MovementServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public void listMovements(ListMovementsRequest request, String authorization,
            StreamObserver<ListMovementsResponse> observer) {
        stub(authorization).listMovements(request, observer);
    }

    public void getMovement(GetMovementRequest request, String authorization,
            StreamObserver<MovementDetailResponse> observer) {
        stub(authorization).getMovement(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void registerMovement(RegisterMovementRequest request, String authorization,
            StreamObserver<MovementDetailResponse> observer) {
        stub(authorization).registerMovement(request, observer);
    }

    /** Repeating it does not void twice: the second one fails with ALREADY_EXISTS. */
    public void voidMovement(VoidMovementRequest request, String authorization,
            StreamObserver<MovementDetailResponse> observer) {
        stub(authorization).voidMovement(request, observer);
    }

    /** Replaces the supporting document: repeating it gives the same result. */
    public void attachSupport(AttachSupportRequest request, String authorization,
            StreamObserver<MovementDetailResponse> observer) {
        stub(authorization).attachSupport(request, observer);
    }

    public void getSupport(GetMovementRequest request, String authorization, StreamObserver<SupportFile> observer) {
        stub(authorization).withMaxInboundMessageSize(MAX_FILE_MESSAGE_BYTES).getSupport(request, observer);
    }

    public void exportMovements(ExportMovementsRequest request, String authorization,
            StreamObserver<MovementExport> observer) {
        stub(authorization).withMaxInboundMessageSize(MAX_FILE_MESSAGE_BYTES).exportMovements(request, observer);
    }

    public void listMoneyAccounts(ListMoneyAccountsRequest request, String authorization,
            StreamObserver<ListMoneyAccountsResponse> observer) {
        stub(authorization).listMoneyAccounts(request, observer);
    }

    public void createMoneyAccount(CreateMoneyAccountRequest request, String authorization,
            StreamObserver<MoneyAccount> observer) {
        stub(authorization).createMoneyAccount(request, observer);
    }

    public void updateMoneyAccount(UpdateMoneyAccountRequest request, String authorization,
            StreamObserver<MoneyAccount> observer) {
        stub(authorization).updateMoneyAccount(request, observer);
    }

    public void listAccountBalances(ListAccountBalancesRequest request, String authorization,
            StreamObserver<ListAccountBalancesResponse> observer) {
        stub(authorization).listAccountBalances(request, observer);
    }

    public void getCashFlow(CashFlowRequest request, String authorization, StreamObserver<CashFlowResponse> observer) {
        stub(authorization).getCashFlow(request, observer);
    }

    public void setStartingBalance(SetStartingBalanceRequest request, String authorization,
            StreamObserver<AccountBalance> observer) {
        stub(authorization).setStartingBalance(request, observer);
    }

    private MovementServiceGrpc.MovementServiceStub stub(String authorization) {
        return GrpcClient.withTimeout(MovementServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
