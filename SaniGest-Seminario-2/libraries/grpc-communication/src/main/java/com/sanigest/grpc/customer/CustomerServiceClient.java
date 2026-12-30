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
 * Reusable client of the customers gRPC contract. The channel belongs to the caller; each call carries the configured
 * deadline, the user's {@code authorization} header and the correlation identifier.
 * <p>
 * It does not retry: a {@code DEADLINE_EXCEEDED} or {@code UNAVAILABLE} does not guarantee that the customer was not
 * registered.
 * A manual retry with the same document gets {@code ALREADY_EXISTS}.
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

    /** Write: it is never retried automatically. {@code request} is SENSITIVE and is not logged here. */
    public void createCustomer(CreateCustomerRequest request, String authorization,
            StreamObserver<CustomerResponse> observer) {
        authenticatedStub(authorization).createCustomer(request, observer);
    }

    /** Write: it is never retried automatically. {@code request} is SENSITIVE and is not logged here. */
    public void updateCustomer(UpdateCustomerRequest request, String authorization,
            StreamObserver<CustomerResponse> observer) {
        authenticatedStub(authorization).updateCustomer(request, observer);
    }

    /** Write: it is never retried automatically. {@code request} is SENSITIVE and is not logged here. */
    public void importCustomers(ImportCustomersRequest request, String authorization,
            StreamObserver<ImportCustomersResponse> observer) {
        authenticatedStub(authorization).importCustomers(request, observer);
    }

    /** Reads the record. The response is SENSITIVE. */
    public void getCustomer(GetCustomerRequest request, String authorization,
            StreamObserver<CustomerResponse> observer) {
        authenticatedStub(authorization).getCustomer(request, observer);
    }

    /**
     * Blocking variant of the record read for services with blocking threads (Spring MVC + JPA), bounded by the
     * same deadline. Do not use on reactive event loops.
     */
    public CustomerResponse getCustomer(GetCustomerRequest request, String authorization) {
        return GrpcClient.withTimeout(CustomerServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .getCustomer(request);
    }

    /** Blocking read, like {@link #getCustomer(GetCustomerRequest, String)}. {@code request} is SENSITIVE. */
    public FindCustomersResponse findCustomers(FindCustomersRequest request, String authorization) {
        return GrpcClient.withTimeout(CustomerServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(authorizationInterceptor(authorization), CorrelationId.clientInterceptor())
            .findCustomers(request);
    }

    /** Read. {@code request} may carry a document as search text: it is not logged here. */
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
