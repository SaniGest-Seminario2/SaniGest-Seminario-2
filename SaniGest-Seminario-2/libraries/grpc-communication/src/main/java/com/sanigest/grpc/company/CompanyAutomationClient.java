package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.CompanyAutomationServiceGrpc;
import com.sanigest.contract.company.v1.GetReminderSenderRequest;
import com.sanigest.contract.company.v1.ReminderSenderResponse;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.grpc.GrpcClient;

import java.time.Duration;
import java.util.Objects;

/**
 * Cliente de {@code CompanyAutomationService} (Company Service).
 * Para tareas programadas: no hay usuario, así que la llamada solo lleva la credencial de servicio que pone el canal.
 * Bloqueante, con el deadline configurado y sin reintentos.
 */
public class CompanyAutomationClient {

    private final GrpcClient client;
    private final Duration timeout;

    public CompanyAutomationClient(GrpcClient client, Duration timeout) {
        this.client = Objects.requireNonNull(client, "client");
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
    }

    public ReminderSenderResponse getReminderSender(GetReminderSenderRequest request) {
        return GrpcClient.withTimeout(CompanyAutomationServiceGrpc.newBlockingStub(client.channel()), timeout)
            .withInterceptors(CorrelationId.clientInterceptor()).getReminderSender(request);
    }
}
