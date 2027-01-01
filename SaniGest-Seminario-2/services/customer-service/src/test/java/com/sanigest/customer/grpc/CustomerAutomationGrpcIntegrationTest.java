package com.sanigest.customer.grpc;

import static com.sanigest.customer.support.CustomerCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.customer.v1.CustomerAutomationServiceGrpc;
import com.sanigest.contract.customer.v1.GetReminderContactRequest;
import com.sanigest.contract.customer.v1.ReminderContactResponse;
import com.sanigest.customer.config.PostgreSqlTestConfig;
import com.sanigest.customer.repository.CustomerRepository;
import com.sanigest.customer.service.CustomerService;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.customer.CustomerAutomationClient;
import com.sanigest.security.identity.ServiceAuthenticationProperties;

import io.grpc.InsecureChannelCredentials;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

/** A customer's email for the automatic reminders: no user, so only the authorized service gets in. */
@SpringBootTest(properties = {
    "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1/realms/sanigest",
    "spring.security.oauth2.resourceserver.jwt.jwk-set-uri=http://127.0.0.1:1/realms/sanigest/protocol/openid-connect/certs"
})
@Import(PostgreSqlTestConfig.class)
class CustomerAutomationGrpcIntegrationTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");

    @Autowired private CustomerAutomationGrpcService service;
    @Autowired private CustomerService customers;
    @Autowired private CustomerRepository repository;
    @Autowired private GrpcServer server;
    @Autowired private ServiceAuthenticationProperties matrix;

    @BeforeEach
    void clean() {
        repository.deleteAll();
    }

    private static GetReminderContactRequest request(long companyId, UUID customerId) {
        return GetReminderContactRequest.newBuilder().setCompanyId(companyId).setCustomerId(customerId.toString()).build();
    }

    private String email(long companyId, UUID customerId) {
        var result = new AtomicReference<String>();
        service.getReminderContact(request(companyId, customerId), new StreamObserver<>() {
            @Override public void onNext(ReminderContactResponse response) { result.set(response.getEmail()); }
            @Override public void onError(Throwable error) { fail(error); }
            @Override public void onCompleted() {}
        });
        return result.get();
    }

    @Test
    void returnsTheEmailOnlyWithinTheCompany() {
        var customer = customers.create(individual(10, CEDULA), ACTOR);
        assertEquals("juan@example.com", email(10, customer.getId()));
        assertEquals("", email(11, customer.getId()));
        assertEquals("", email(10, UUID.randomUUID()));
    }

    @Test
    void theServerRejectsACallWithoutServiceCredentials() {
        try (var channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
            var client = new CustomerAutomationClient(channel, Duration.ofSeconds(5));
            var exception = assertThrows(StatusRuntimeException.class,
                () -> client.getReminderContact(request(10, UUID.randomUUID())));
            assertEquals(Status.Code.UNAUTHENTICATED, exception.getStatus().getCode());
        }
    }

    /** The gateway has {@code CustomerService/*}: it must not reach this service, or anyone would read emails without permission. */
    @Test
    void theGatewayIsNotAllowed() {
        assertFalse(matrix.allows("sanigest-gateway-service",
            CustomerAutomationServiceGrpc.getGetReminderContactMethod().getFullMethodName()));
    }
}
