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
 * Cliente reutilizable del contrato gRPC de cuentas por pagar y pagos a proveedores (purchasing-service). El canal pertenece al
 * llamador; cada llamada lleva el deadline configurado, el header {@code authorization} del usuario y el identificador
 * de correlación.
 * <p>
 * No reintenta. El pago es idempotente por {@code idempotency_key}: un reintento <b>manual</b> con la misma clave tras un
 * {@code DEADLINE_EXCEEDED} devuelve el pago ya registrado, sin duplicarlo.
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

    /** Lectura. {@code request} puede llevar texto de búsqueda: no se registra aquí. */
    public void listPayables(ListPayablesRequest request, String authorization,
            StreamObserver<ListPayablesResponse> observer) {
        authenticatedStub(authorization).listPayables(request, observer);
    }

    /** Lectura de la antigüedad de saldos por proveedor. */
    public void listPayablesBySupplier(ListPayablesBySupplierRequest request, String authorization,
            StreamObserver<ListPayablesBySupplierResponse> observer) {
        authenticatedStub(authorization).listPayablesBySupplier(request, observer);
    }

    /** Lectura de la ficha con el historial de pagos. */
    public void getPayable(GetPayableRequest request, String authorization,
            StreamObserver<PayableResponse> observer) {
        authenticatedStub(authorization).getPayable(request, observer);
    }

    /** Lectura de las tasas de retención. */
    public void listWithholdingRates(ListWithholdingRatesRequest request, String authorization,
            StreamObserver<ListWithholdingRatesResponse> observer) {
        authenticatedStub(authorization).listWithholdingRates(request, observer);
    }

    /** Escritura idempotente por clave: nunca se reintenta automáticamente. */
    public void registerSupplierPayment(RegisterSupplierPaymentRequest request, String authorization,
            StreamObserver<RegisterSupplierPaymentResponse> observer) {
        authenticatedStub(authorization).registerSupplierPayment(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void importOpeningPayables(ImportOpeningPayablesRequest request, String authorization,
            StreamObserver<ImportOpeningPayablesResponse> observer) {
        authenticatedStub(authorization).importOpeningPayables(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. */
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
