package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.AccountBalance;
import com.sanigest.contract.billing.v1.CreateMoneyAccountRequest;
import com.sanigest.contract.billing.v1.GetMovementRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesRequest;
import com.sanigest.contract.billing.v1.ListAccountBalancesResponse;
import com.sanigest.contract.billing.v1.ListMoneyAccountsRequest;
import com.sanigest.contract.billing.v1.ListMoneyAccountsResponse;
import com.sanigest.contract.billing.v1.ListMovementsRequest;
import com.sanigest.contract.billing.v1.ListMovementsResponse;
import com.sanigest.contract.billing.v1.MoneyAccount;
import com.sanigest.contract.billing.v1.MovementDetailResponse;
import com.sanigest.contract.billing.v1.MovementServiceGrpc;
import com.sanigest.contract.billing.v1.RegisterMovementRequest;
import com.sanigest.contract.billing.v1.SetStartingBalanceRequest;
import com.sanigest.contract.billing.v1.UpdateMoneyAccountRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de ingresos y egresos (billing-service). El canal pertenece al llamador; cada
 * llamada lleva el deadline configurado, el header {@code authorization} del usuario y el identificador de correlación.
 * <p>
 * No reintenta. Registrar es idempotente por {@code idempotency_key}: un reintento <b>manual</b> con la misma clave
 * tras un {@code DEADLINE_EXCEEDED} devuelve el movimiento ya registrado, sin duplicarlo.
 */
public class MovementServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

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

    /** Escritura idempotente por clave: nunca se reintenta automáticamente. */
    public void registerMovement(RegisterMovementRequest request, String authorization,
            StreamObserver<MovementDetailResponse> observer) {
        stub(authorization).registerMovement(request, observer);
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
