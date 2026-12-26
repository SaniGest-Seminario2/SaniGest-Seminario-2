package com.sanigest.grpc.purchasing;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.GetSupplierRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersResponse;
import com.sanigest.contract.purchasing.v1.ListSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ListSuppliersResponse;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.contract.purchasing.v1.SupplierServiceGrpc;
import com.sanigest.contract.purchasing.v1.UpdateSupplierRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de proveedores (purchasing-service). El canal pertenece al llamador; cada llamada lleva el deadline
 * configurado, el header {@code authorization} del usuario y el identificador de correlación.
 * <p>
 * No reintenta: un {@code DEADLINE_EXCEEDED} o {@code UNAVAILABLE} no garantiza que el proveedor no se haya registrado.
 * Un reintento manual con el mismo documento recibe {@code ALREADY_EXISTS}, igual que repetir una edición
 * con la misma versión.
 */
public class SupplierServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public SupplierServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void createSupplier(CreateSupplierRequest request, String authorization,
            StreamObserver<SupplierResponse> observer) {
        authenticatedStub(authorization).createSupplier(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void importSuppliers(ImportSuppliersRequest request, String authorization,
            StreamObserver<ImportSuppliersResponse> observer) {
        authenticatedStub(authorization).importSuppliers(request, observer);
    }

    /** Lectura. {@code request} puede llevar texto de búsqueda con datos de contacto: no se registra aquí. */
    public void listSuppliers(ListSuppliersRequest request, String authorization,
            StreamObserver<ListSuppliersResponse> observer) {
        authenticatedStub(authorization).listSuppliers(request, observer);
    }

    /** Lectura de la ficha. */
    public void getSupplier(GetSupplierRequest request, String authorization,
            StreamObserver<SupplierResponse> observer) {
        authenticatedStub(authorization).getSupplier(request, observer);
    }

    /**
     * Variante bloqueante de la ficha para servicios con hilos bloqueantes (Spring MVC + JPA), acotada por el mismo
     * deadline. No usar sobre event loops reactivos.
     *
     * @throws io.grpc.StatusRuntimeException con el código de estado devuelto o generado por gRPC
     */
    public SupplierResponse getSupplier(GetSupplierRequest request, String authorization) {
        return GrpcClient.withTimeout(SupplierServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getSupplier(request);
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void updateSupplier(UpdateSupplierRequest request, String authorization,
            StreamObserver<SupplierResponse> observer) {
        authenticatedStub(authorization).updateSupplier(request, observer);
    }

    private SupplierServiceGrpc.SupplierServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(SupplierServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
