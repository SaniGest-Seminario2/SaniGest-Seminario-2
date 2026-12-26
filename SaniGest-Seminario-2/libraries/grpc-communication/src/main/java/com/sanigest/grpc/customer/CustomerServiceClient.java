package com.sanigest.grpc.customer;

import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerResponse;
import com.sanigest.contract.customer.v1.CustomerServiceGrpc;
import com.sanigest.contract.customer.v1.FindCustomersRequest;
import com.sanigest.contract.customer.v1.FindCustomersResponse;
import com.sanigest.contract.customer.v1.GetCustomerRequest;
import com.sanigest.contract.customer.v1.ImportCustomersRequest;
import com.sanigest.contract.customer.v1.ImportCustomersResponse;
import com.sanigest.contract.customer.v1.ListCustomersRequest;
import com.sanigest.contract.customer.v1.ListCustomersResponse;
import com.sanigest.contract.customer.v1.UpdateCustomerRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente reutilizable del contrato gRPC de clientes. El canal pertenece al llamador; cada llamada lleva el deadline
 * configurado, el header {@code authorization} del usuario y el identificador de correlación.
 * <p>
 * No reintenta: un {@code DEADLINE_EXCEEDED} o {@code UNAVAILABLE} no garantiza que el cliente no se haya registrado.
 * Un reintento manual con el mismo documento recibe {@code ALREADY_EXISTS}.
 */
public class CustomerServiceClient {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final GrpcClient client;
    private final Duration timeout;

    public CustomerServiceClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void createCustomer(CreateCustomerRequest request, String authorization,
            StreamObserver<CustomerResponse> observer) {
        authenticatedStub(authorization).createCustomer(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void updateCustomer(UpdateCustomerRequest request, String authorization,
            StreamObserver<CustomerResponse> observer) {
        authenticatedStub(authorization).updateCustomer(request, observer);
    }

    /** Escritura: nunca se reintenta automáticamente. {@code request} es SENSIBLE y no se registra aquí. */
    public void importCustomers(ImportCustomersRequest request, String authorization,
            StreamObserver<ImportCustomersResponse> observer) {
        authenticatedStub(authorization).importCustomers(request, observer);
    }

    /** Lectura de la ficha. La respuesta es SENSIBLE. */
    public void getCustomer(GetCustomerRequest request, String authorization,
            StreamObserver<CustomerResponse> observer) {
        authenticatedStub(authorization).getCustomer(request, observer);
    }

    /**
     * Variante bloqueante de la ficha para servicios con hilos bloqueantes (Spring MVC + JPA), acotada por el mismo
     * deadline. No usar sobre event loops reactivos.
     */
    public CustomerResponse getCustomer(GetCustomerRequest request, String authorization) {
        return GrpcClient.withTimeout(CustomerServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getCustomer(request);
    }

    /** Lectura bloqueante, como {@link #getCustomer(GetCustomerRequest, String)}. {@code request} es SENSIBLE. */
    public FindCustomersResponse findCustomers(FindCustomersRequest request, String authorization) {
        return GrpcClient.withTimeout(CustomerServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .findCustomers(request);
    }

    /** Lectura. {@code request} puede llevar un documento como texto de búsqueda: no se registra aquí. */
    public void listCustomers(ListCustomersRequest request, String authorization,
            StreamObserver<ListCustomersResponse> observer) {
        authenticatedStub(authorization).listCustomers(request, observer);
    }

    private CustomerServiceGrpc.CustomerServiceStub authenticatedStub(String authorization) {
        return GrpcClient.withTimeout(CustomerServiceGrpc.newStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor());
    }

    private static ClientInterceptor authorizationInterceptor(String authorization) {
        var metadata = new Metadata();
        metadata.put(AUTHORIZATION, Objects.requireNonNull(authorization, "authorization"));
        return MetadataUtils.newAttachHeadersInterceptor(metadata);
    }
}
