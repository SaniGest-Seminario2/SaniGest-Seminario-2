package com.sanigest.gateway.controllers.invitation;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.company.CompanyServiceClient;

import io.grpc.*;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;

import jakarta.validation.Validation;
import jakarta.validation.ValidatorFactory;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** POST /companies/{companyId}/invitations against a simulated gRPC Company Service. */
class CompanyInvitationGatewayControllerTest {

    private static final String TOKEN = "Bearer test-token";
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String INVITATION_ID = "7b52d0d8-13dc-40a3-a227-784ce970de01";
    private static final String INVITED_BY = "e4d929ba-cc79-41ef-88ec-b29998e5889f";

    private final List<CreateInvitationRequest> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();
    private volatile boolean silent;
    private final CountDownLatch cancelled = new CountDownLatch(1);

    private GrpcServer server;
    private GrpcClient channel;
    private ValidatorFactory validation;
    private CompanyInvitationGatewayController controller;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        ServerInterceptor checkAuth = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                receivedAuthorization.add(headers.get(AUTHORIZATION));
                if (!TOKEN.equals(headers.get(AUTHORIZATION))) {
                    call.close(Status.UNAUTHENTICATED.withDescription("Authentication required"), new Metadata());
                    return new ServerCall.Listener<>() {};
                }
                return next.startCall(call, headers);
            }
        };
        var backend = new CompanyServiceGrpc.CompanyServiceImplBase() {
            @Override
            public void createInvitation(CreateInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
                received.add(request);
                ((ServerCallStreamObserver<CompanyInvitationResponse>) observer).setOnCancelHandler(cancelled::countDown);
                if (silent) {
                    return; // leaves the call open without blocking the server's thread
                }
                var failure = failWith.get();
                if (failure != null) {
                    observer.onError(failure.asRuntimeException());
                    return;
                }
                observer.onNext(CompanyInvitationResponse.newBuilder()
                    .setId(INVITATION_ID)
                    .setCompanyId(request.getCompanyId())
                    .setEmail(request.getEmail().strip().toLowerCase())
                    .setRole(request.getRole())
                    .setStatus(InvitationStatus.INVITATION_STATUS_PENDING)
                    .setInvitedBy(INVITED_BY)
                    .setCreatedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L).setNanos(123_000_000))
                    .setExpiresAt(Timestamp.newBuilder().setSeconds(1_797_429_600L))
                    .build());
                observer.onCompleted();
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(backend, checkAuth)).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        validation = Validation.buildDefaultValidatorFactory();
        controller = new CompanyInvitationGatewayController(new CompanyServiceClient(channel, Duration.ofSeconds(5)),
            validation.getValidator());
        webClient = WebTestClient.bindToController(controller).webFilter(new ContractCheck()).build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
        validation.close();
    }

    @Test
    void createsInvitationAndReturns201WithApiResponse() {
        webClient.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("email", "accountant@example.com", "role", "ACCOUNTANT"))
            .exchange()
            .expectStatus().isCreated()
            .expectHeader().doesNotExist("Location")
            .expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.message").isEqualTo("Invitation created")
            .jsonPath("$.data.id").isEqualTo(INVITATION_ID)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.email").isEqualTo("accountant@example.com")
            .jsonPath("$.data.role").isEqualTo("ACCOUNTANT")
            .jsonPath("$.data.status").isEqualTo("PENDING")
            .jsonPath("$.data.invitedBy").isEqualTo(INVITED_BY)
            .jsonPath("$.data.createdAt").isEqualTo("2026-12-14T14:00:00.123Z")
            .jsonPath("$.data.expiresAt").isEqualTo("2026-12-16T14:00:00Z")
            .jsonPath("$.data.unknownProperties").doesNotExist();

        assertEquals(1, received.size());
        var request = received.get(0);
        assertEquals(10L, request.getCompanyId(), "companyId comes from the path");
        assertEquals("accountant@example.com", request.getEmail());
        assertEquals(CompanyRole.COMPANY_ROLE_ACCOUNTANT, request.getRole());
        assertEquals(List.of(TOKEN), receivedAuthorization, "The original Authorization is propagated");
    }

    @ParameterizedTest
    @CsvSource({
        "OWNER,              COMPANY_ROLE_OWNER",
        "ADMIN,              COMPANY_ROLE_ADMIN",
        "BILLER,             COMPANY_ROLE_BILLER",
        "CASHIER,            COMPANY_ROLE_CASHIER",
        "PURCHASING_MANAGER, COMPANY_ROLE_PURCHASING_MANAGER",
        "ACCOUNTANT,         COMPANY_ROLE_ACCOUNTANT",
        "VIEWER,             COMPANY_ROLE_VIEWER",
    })
    void mapsRolesExplicitly(String rest, CompanyRole proto) {
        assertEquals(proto, CompanyInvitationGatewayController.toProto(rest));
        assertEquals(rest, CompanyInvitationGatewayController.toRest(proto));
    }

    @Test
    void responseContainsNoSecrets() {
        String body = new String(webClient.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
            .bodyValue(Map.of("email", "accountant@example.com", "role", "ACCOUNTANT"))
            .exchange().expectStatus().isCreated().expectBody().returnResult().getResponseBody()).toLowerCase();

        for (String forbidden : new String[] {"token", "hash", "cipher", "nonce", "aad", "key", "link", "http"}) {
            assertFalse(body.contains(forbidden), forbidden + " on " + body);
        }
    }

    @Test
    void missingAuthorizationIs401WithoutCallingCompanyService() {
        webClient.post().uri("/companies/10/invitations")
            .bodyValue(Map.of("email", "accountant@example.com", "role", "ACCOUNTANT"))
            .exchange().expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.success").isEqualTo(false).jsonPath("$.message").isEqualTo("Authentication required");
        webClient.post().uri("/companies/10/invitations").header("Authorization", "  ")
            .contentType(MediaType.APPLICATION_JSON).bodyValue("{not json")
            .exchange().expectStatus().isUnauthorized();

        assertTrue(received.isEmpty());
        assertTrue(receivedAuthorization.isEmpty());
    }

    @Test
    void invalidJwtIs401() {
        webClient.post().uri("/companies/10/invitations").header("Authorization", "Bearer expired")
            .bodyValue(Map.of("email", "accountant@example.com", "role", "ACCOUNTANT"))
            .exchange().expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.success").isEqualTo(false);
        assertTrue(received.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "no-es-correo", "a@b", "a@@example.com"})
    void invalidEmailIs400(String email) {
        expectValidationError("/companies/10/invitations", Map.of("email", email, "role", "ACCOUNTANT"), "email:");
    }

    @Test
    void missingEmailIs400() {
        expectValidationError("/companies/10/invitations", Map.of("role", "ACCOUNTANT"), "email: Required");
    }

    @Test
    void tooLongEmailIs400() {
        String email = "a".repeat(64) + "@" + "b".repeat(186) + ".com";
        assertEquals(255, email.length());
        expectValidationError("/companies/10/invitations", Map.of("email", email, "role", "ACCOUNTANT"), "email:");
    }

    @Test
    void missingRoleIs400() {
        expectValidationError("/companies/10/invitations", Map.of("email", "a@example.com"), "role: Required");
    }

    @ParameterizedTest
    @ValueSource(strings = {"SUPERADMIN", "accountant", "COMPANY_ROLE_ACCOUNTANT", "COMPANY_ROLE_UNSPECIFIED"})
    void unknownRoleIs400(String role) {
        expectValidationError("/companies/10/invitations", Map.of("email", "a@example.com", "role", role), "role: Invalid value");
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-5", "abc", "9223372036854775808", "1.5"})
    void invalidCompanyIdIs400(String companyId) {
        expectValidationError("/companies/" + companyId + "/invitations", Map.of("email", "a@example.com", "role", "VIEWER"),
            "companyId: Must be a positive ID");
    }

    @Test
    void unknownOrForbiddenFieldsAreRejected() {
        var body = new LinkedHashMap<String, Object>();
        body.put("email", "a@example.com");
        body.put("role", "VIEWER");
        body.put("companyId", 99);
        body.put("invitedBy", INVITED_BY);
        body.put("status", "ACCEPTED");
        body.put("tokenHash", "x");

        String details = expectValidationError("/companies/10/invitations", body, "Field not allowed");
        for (String field : new String[] {"companyId", "invitedBy", "status", "tokenHash"}) {
            assertTrue(details.contains(field + ": Field not allowed"), details);
        }
    }

    @Test
    void anyOtherPropertyIsRejectedEvenWhenEmpty() {
        expectValidationError("/companies/10/invitations",
            Map.of("email", "a@example.com", "role", "VIEWER", "unknownProperties", Map.of()),
            "unknownProperties: Field not allowed");
    }

    @Test
    void nonTextValuesAreRejected() {
        String details = expectValidationError("/companies/10/invitations",
            Map.of("email", List.of("a@example.com"), "role", 6), "email: Must be text");
        assertTrue(details.contains("role: Must be text"), details);
        assertFalse(details.contains("Required"), details);
    }

    @Test
    void nonJsonContentTypeIs415WithApiResponse() {
        webClient.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
            .contentType(MediaType.TEXT_PLAIN).bodyValue("email=a@example.com")
            .exchange().expectStatus().isEqualTo(415)
            .expectBody().jsonPath("$.success").isEqualTo(false);
        assertTrue(received.isEmpty());
    }

    @Test
    void malformedOrMissingBodyIs400WithApiResponse() {
        for (String raw : new String[] {"{not json", "[]", "\"text\""}) {
            webClient.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(raw)
                .exchange().expectStatus().isBadRequest()
                .expectBody().jsonPath("$.success").isEqualTo(false).jsonPath("$.data")
                .value(propertyValue -> assertTrue(
                    propertyValue.toString().startsWith("body:"), propertyValue.toString()));
        }
        webClient.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
            .contentType(MediaType.APPLICATION_JSON)
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.success").isEqualTo(false)
            .jsonPath("$.errors[0].field").isEqualTo("body").jsonPath("$.errors[0].code").isEqualTo("invalidBody");
        assertTrue(received.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "INVALID_ARGUMENT,  400",
        "PERMISSION_DENIED, 403",
        "NOT_FOUND,         404",
        "ALREADY_EXISTS,    409",
        "UNAVAILABLE,       503",
        "DEADLINE_EXCEEDED, 504",
        "INTERNAL,          500",
        "UNKNOWN,           500",
    })
    void grpcErrorsAreMappedWithTheSharedErrorMapper(Status.Code code, int http) {
        failWith.set(Status.fromCode(code).withDescription("detalle interno de " + code));

        var body = new String(webClient.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
            .bodyValue(Map.of("email", "accountant@example.com", "role", "ACCOUNTANT"))
            .exchange().expectStatus().isEqualTo(http)
            .expectBody().jsonPath("$.success").isEqualTo(false).returnResult().getResponseBody());

        if (code != Status.Code.INVALID_ARGUMENT) {
            assertFalse(body.contains("detalle interno"), "Only INVALID_ARGUMENT exposes its description: " + body);
        }
    }

    @Test
    void deadlineExceededIs504AndIsNotRetried() {
        silent = true;
        var slow = WebTestClient.bindToController(new CompanyInvitationGatewayController(
            new CompanyServiceClient(channel, Duration.ofMillis(200)), validation.getValidator())).webFilter(new ContractCheck()).build();

        slow.post().uri("/companies/10/invitations").header("Authorization", TOKEN)
            .bodyValue(Map.of("email", "accountant@example.com", "role", "ACCOUNTANT"))
            .exchange().expectStatus().isEqualTo(504);

        assertEquals(1, received.size(), "No automatic retries");
    }

    @Test
    void doesNotBlockTheCallingThreadAndCancelsTheGrpcCallOnDispose() throws Exception {
        silent = true;
        var emitted = new AtomicReference<Object>();

        long started = System.nanoTime();
        var subscription = controller.createInvitation("10", TOKEN,
                reactor.core.publisher.Mono.just(Map.<String, Object>of("email", "accountant@example.com", "role", "ACCOUNTANT")))
            .subscribe(emitted::set);
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        // The backend is still held: if the controller blocked, subscribe would not have returned.
        assertTrue(elapsedMillis < 1_000, "subscribe returned in " + elapsedMillis + " ms");
        awaitTrue(() -> received.size() == 1);
        assertNull(emitted.get());

        subscription.dispose();
        assertTrue(cancelled.await(5, TimeUnit.SECONDS), "HTTP cancellation cancels the gRPC call");
        assertNull(emitted.get());
    }

    @Test
    void concurrentRequestsAreIndependent() {
        for (int i = 1; i <= 5; i++) {
            webClient.post().uri("/companies/" + i + "/invitations").header("Authorization", TOKEN)
                .bodyValue(Map.of("email", "user" + i + "@example.com", "role", "VIEWER"))
                .exchange().expectStatus().isCreated().expectBody().jsonPath("$.data.companyId").isEqualTo(i);
        }
        assertEquals(5, received.size());
    }

    private String expectValidationError(String uri, Map<String, ?> body, String expectedFragment) {
        var details = new AtomicReference<String>();
        webClient.post().uri(uri).header("Authorization", TOKEN).contentType(MediaType.APPLICATION_JSON).bodyValue(body)
            .exchange().expectStatus().isBadRequest()
            .expectBody()
            .jsonPath("$.success").isEqualTo(false)
            .jsonPath("$.message").isEqualTo("Validation error")
            .jsonPath("$.data").value(propertyValue -> details.set(propertyValue.toString()));
        assertTrue(details.get().contains(expectedFragment), details.get());
        assertTrue(received.isEmpty(), "An invalid request does not reach Company Service");
        return details.get();
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("Condition not reached");
            Thread.sleep(10);
        }
    }
}
