package com.sanigest.grpc.customer;

import com.sanigest.contract.customer.v1.CustomerAutomationServiceGrpc;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.contract.customer.v1.ReminderContactResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente de {@code CustomerAutomationService} (Customer Service). La respuesta es SENSIBLE.
 * Para tareas programadas: no hay usuario, así que la llamada solo lleva la credencial de servicio que pone el canal.
 * Bloqueante, con el deadline configurado y sin reintentos.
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
