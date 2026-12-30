package com.sanigest.grpc.customer;

import com.sanigest.contract.customer.v1.CustomerAutomationServiceGrpc;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.contract.customer.v1.ReminderContactResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import java.time.Duration;
import java.util.Objects;

/**
 * Client of {@code CustomerAutomationService} (Customer Service). The response is SENSITIVE.
 * For scheduled tasks: there is no user, so the call only carries the service credential set by the channel.
 * Blocking, with the configured deadline and no retries.
 */
public class CustomerAutomationClient {

    private final GrpcClient client;
    private final Duration timeout;

    public CustomerAutomationClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public ReminderContactResponse getReminderContact(GetReminderContactRequest request) {
        return GrpcClient.withTimeout(CustomerAutomationServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(CorrelationId.clientInterceptor()).getReminderContact(request);
    }
}
