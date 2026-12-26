package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableRequest;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.GetReceivableRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.ListReceivablesResponse;
import com.sanigest.contract.billing.v1.ReceivableResponse;
import com.sanigest.contract.billing.v1.ReceivableServiceGrpc;
import com.sanigest.contract.billing.v1.GetReminderScheduleRequest;
import com.sanigest.contract.billing.v1.ReminderScheduleResponse;
import com.sanigest.contract.billing.v1.UpdateReminderScheduleRequest;
import com.sanigest.contract.billing.v1.SendCollectionReminderRequest;
import com.sanigest.contract.billing.v1.SendCollectionReminderResponse;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.RegisterPaymentResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de cuentas por cobrar y cobros (billing-service). El canal pertenece al
 * llamador; cada llamada lleva el deadline configurado, el header {@code authorization} del usuario y el identificador
 * de correlación.
 * <p>
 * No reintenta. El cobro es idempotente por {@code idempotency_key}: un reintento <b>manual</b> con la misma clave tras un
 * {@code DEADLINE_EXCEEDED} devuelve el cobro ya registrado, sin duplicarlo.
 */
public class ReceivableServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public ReceivableServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Lectura. {@code request} puede llevar texto de búsqueda: no se registra aquí. */
    public void listReceivables(ListReceivablesRequest request, String authorization,
            StreamObserver<ListReceivablesResponse> observer) {
        authenticatedStub(authorization).listReceivables(request, observer);
    }

    /** Lectura de la antigüedad de saldos por cliente. */
    public void listReceivablesByCustomer(ListReceivablesByCustomerRequest request, String authorization,
            StreamObserver<ListReceivablesByCustomerResponse> observer) {
        authenticatedStub(authorization).listReceivablesByCustomer(request, observer);
    }

    /** Lectura de la ficha con el historial de cobros. */
    public void getReceivable(GetReceivableRequest request, String authorization,
            StreamObserver<ReceivableResponse> observer) {
        authenticatedStub(authorization).getReceivable(request, observer);
    }

    /** Lectura del saldo pendiente de varios clientes. */
    public void getCustomerBalances(GetCustomerBalancesRequest request, String authorization,
            StreamObserver<CustomerBalancesResponse> observer) {
        authenticatedStub(authorization).getCustomerBalances(request, observer);
    }

    /** Escritura idempotente por clave: nunca se reintenta automáticamente. */
    public void registerPayment(RegisterPaymentRequest request, String authorization,
            StreamObserver<RegisterPaymentResponse> observer) {
        authenticatedStub(authorization).registerPayment(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void importOpeningReceivables(ImportOpeningReceivablesRequest request, String authorization,
            StreamObserver<ImportOpeningReceivablesResponse> observer) {
        authenticatedStub(authorization).importOpeningReceivables(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. */
    public void deleteOpeningReceivable(DeleteOpeningReceivableRequest request, String authorization,
            StreamObserver<DeleteOpeningReceivableResponse> observer) {
        authenticatedStub(authorization).deleteOpeningReceivable(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. La respuesta es SENSIBLE y no se registra aquí. */
    public void sendCollectionReminder(SendCollectionReminderRequest request, String authorization,
            StreamObserver<SendCollectionReminderResponse> observer) {
        authenticatedStub(authorization).sendCollectionReminder(request, observer);
    }

    public void getReminderSchedule(GetReminderScheduleRequest request, String authorization,
            StreamObserver<ReminderScheduleResponse> observer) {
        authenticatedStub(authorization).getReminderSchedule(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. */
    public void updateReminderSchedule(UpdateReminderScheduleRequest request, String authorization,
            StreamObserver<ReminderScheduleResponse> observer) {
        authenticatedStub(authorization).updateReminderSchedule(request, observer);
    }

    private ReceivableServiceGrpc.ReceivableServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(ReceivableServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
