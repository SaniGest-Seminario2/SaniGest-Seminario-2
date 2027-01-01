package com.sanigest.grpc.billing;

import com.sanigest.contract.billing.v1.CustomerBalancesResponse;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableRequest;
import com.sanigest.contract.billing.v1.DeleteOpeningReceivableResponse;
import com.sanigest.contract.billing.v1.GetCustomerBalancesRequest;
import com.sanigest.contract.billing.v1.GetReceivableRequest;
import com.sanigest.contract.billing.v1.GetReminderScheduleRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesRequest;
import com.sanigest.contract.billing.v1.ImportOpeningReceivablesResponse;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsRequest;
import com.sanigest.contract.billing.v1.ListCustomerPaymentsResponse;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerRequest;
import com.sanigest.contract.billing.v1.ListReceivablesByCustomerResponse;
import com.sanigest.contract.billing.v1.ListReceivablesRequest;
import com.sanigest.contract.billing.v1.ListReceivablesResponse;
import com.sanigest.contract.billing.v1.ReceivableResponse;
import com.sanigest.contract.billing.v1.ReceivableServiceGrpc;
import com.sanigest.contract.billing.v1.RegisterPaymentRequest;
import com.sanigest.contract.billing.v1.RegisterPaymentResponse;
import com.sanigest.contract.billing.v1.ReminderScheduleResponse;
import com.sanigest.contract.billing.v1.SendCollectionReminderRequest;
import com.sanigest.contract.billing.v1.SendCollectionReminderResponse;
import com.sanigest.contract.billing.v1.UpdateReminderScheduleRequest;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import io.grpc.ClientInterceptor;
import io.grpc.Metadata;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.Objects;

/**
 * Reusable client of the accounts receivable and collections gRPC contract (billing-service). The channel belongs to the
 * caller; each call carries the configured deadline, the user's {@code authorization} header and the correlation
 * identifier.
 * <p>
 * It does not retry. A collection is idempotent by {@code idempotency_key}: a <b>manual</b> retry with the same key after
 * a {@code DEADLINE_EXCEEDED} returns the collection already recorded, without duplicating it.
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

    /** Read. {@code request} may carry search text: it is not logged here. */
    public void listReceivables(ListReceivablesRequest request, String authorization,
            StreamObserver<ListReceivablesResponse> observer) {
        authenticatedStub(authorization).listReceivables(request, observer);
    }

    /** Reads the aging of balances per customer. */
    public void listReceivablesByCustomer(ListReceivablesByCustomerRequest request, String authorization,
            StreamObserver<ListReceivablesByCustomerResponse> observer) {
        authenticatedStub(authorization).listReceivablesByCustomer(request, observer);
    }

    /** Reads the record with the collection history. */
    public void getReceivable(GetReceivableRequest request, String authorization,
            StreamObserver<ReceivableResponse> observer) {
        authenticatedStub(authorization).getReceivable(request, observer);
    }

    /** Reads the outstanding balance of several customers. */
    public void getCustomerBalances(GetCustomerBalancesRequest request, String authorization,
            StreamObserver<CustomerBalancesResponse> observer) {
        authenticatedStub(authorization).getCustomerBalances(request, observer);
    }

    /** Reads a customer's collections. */
    public void listCustomerPayments(ListCustomerPaymentsRequest request, String authorization,
            StreamObserver<ListCustomerPaymentsResponse> observer) {
        authenticatedStub(authorization).listCustomerPayments(request, observer);
    }

    /** Write idempotent by key: it is never retried automatically. */
    public void registerPayment(RegisterPaymentRequest request, String authorization,
            StreamObserver<RegisterPaymentResponse> observer) {
        authenticatedStub(authorization).registerPayment(request, observer);
    }

    /** Write: it is never retried automatically. {@code request} is SENSITIVE and is not logged here. */
    public void importOpeningReceivables(ImportOpeningReceivablesRequest request, String authorization,
            StreamObserver<ImportOpeningReceivablesResponse> observer) {
        authenticatedStub(authorization).importOpeningReceivables(request, observer);
    }

    /** Write: it is never retried automatically. */
    public void deleteOpeningReceivable(DeleteOpeningReceivableRequest request, String authorization,
            StreamObserver<DeleteOpeningReceivableResponse> observer) {
        authenticatedStub(authorization).deleteOpeningReceivable(request, observer);
    }

    /** Write: it is never retried automatically. The response is SENSITIVE and is not logged here. */
    public void sendCollectionReminder(SendCollectionReminderRequest request, String authorization,
            StreamObserver<SendCollectionReminderResponse> observer) {
        authenticatedStub(authorization).sendCollectionReminder(request, observer);
    }

    public void getReminderSchedule(GetReminderScheduleRequest request, String authorization,
            StreamObserver<ReminderScheduleResponse> observer) {
        authenticatedStub(authorization).getReminderSchedule(request, observer);
    }

    /** Write: it is never retried automatically. */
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
