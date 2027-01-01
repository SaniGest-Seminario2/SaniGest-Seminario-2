package com.sanigest.gateway.controllers.invitation;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.gateway.dtos.invitation.AcceptInvitationBody;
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

/** POST /invitations/{invitationId}/accept against a simulated gRPC Company Service. Synthetic tokens. */
class InvitationGatewayControllerTest {

    private static final String JWT = "Bearer recipient-token";
    private static final Metadata.Key<String> AUTHORIZATION = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String INVITATION_ID = "7b52d0d8-13dc-40a3-a227-784ce970de01";
    private static final String MEMBERSHIP_ID = "c76aa160-a12f-40ec-a93c-b305fc93dd01";
    private static final String USER_ID = "16e6b328-d953-4ebc-a277-c301a0ac182d";
    private static final String TOKEN = "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABC";
    private static final String URI = "/invitations/" + INVITATION_ID + "/accept";

    private final List<AcceptInvitationRequest> received = Collections.synchronizedList(new ArrayList<>());
    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final AtomicReference<Status> failWith = new AtomicReference<>();
    private final AtomicReference<MembershipStatus> membershipStatus = new AtomicReference<>(MembershipStatus.MEMBERSHIP_STATUS_ACTIVE);
    private volatile boolean silent;
    private final CountDownLatch cancelled = new CountDownLatch(1);

    private GrpcServer server;
    private GrpcClient channel;
    private ValidatorFactory validation;
    private InvitationGatewayController controller;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        ServerInterceptor checkAuth = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                receivedAuthorization.add(headers.get(AUTHORIZATION));
                if (!JWT.equals(headers.get(AUTHORIZATION))) {
                    call.close(Status.UNAUTHENTICATED.withDescription("Authentication required"), new Metadata());
                    return new ServerCall.Listener<>() {};
                }
                return next.startCall(call, headers);
            }
        };
        var backend = new CompanyServiceGrpc.CompanyServiceImplBase() {
            @Override
            public void acceptInvitation(AcceptInvitationRequest request, StreamObserver<AcceptInvitationResponse> observer) {
                received.add(request);
                ((ServerCallStreamObserver<AcceptInvitationResponse>) observer).setOnCancelHandler(cancelled::countDown);
                if (silent) {
                    return; // leaves the call open without blocking the server's thread
                }
                var failure = failWith.get();
                if (failure != null) {
                    observer.onError(failure.asRuntimeException());
                    return;
                }
                observer.onNext(AcceptInvitationResponse.newBuilder()
                    .setInvitationId(request.getInvitationId())
                    .setMembershipId(MEMBERSHIP_ID)
                    .setCompanyId(10)
                    .setUserId(USER_ID)
                    .setRole(CompanyRole.COMPANY_ROLE_ACCOUNTANT)
                    .setMembershipStatus(membershipStatus.get())
                    .setInvitationStatus(InvitationStatus.INVITATION_STATUS_ACCEPTED)
                    .setAcceptedAt(Timestamp.newBuilder().setSeconds(1_797_264_000L).setNanos(123_456_000))
                    .build());
                observer.onCompleted();
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(backend, checkAuth)).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        validation = Validation.buildDefaultValidatorFactory();
        controller = new InvitationGatewayController(new CompanyServiceClient(channel, Duration.ofSeconds(5)),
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
    void acceptsAndReturns200WithApiResponseAndNoStore() {
        webClient.post().uri(URI).header("Authorization", JWT)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("token", TOKEN))
            .exchange()
            .expectStatus().isOk()
            .expectHeader().valueEquals("Cache-Control", "no-store")
            .expectHeader().doesNotExist("Location")
            .expectBody()
            .jsonPath("$.success").isEqualTo(true)
            .jsonPath("$.message").isEqualTo("Invitation accepted")
            .jsonPath("$.data.invitationId").isEqualTo(INVITATION_ID)
            .jsonPath("$.data.membershipId").isEqualTo(MEMBERSHIP_ID)
            .jsonPath("$.data.companyId").isEqualTo(10)
            .jsonPath("$.data.userId").isEqualTo(USER_ID)
            .jsonPath("$.data.role").isEqualTo("ACCOUNTANT")
            .jsonPath("$.data.membershipStatus").isEqualTo("ACTIVE")
            .jsonPath("$.data.invitationStatus").isEqualTo("ACCEPTED")
            .jsonPath("$.data.acceptedAt").isEqualTo("2026-12-14T16:00:00.123456Z");

        assertEquals(1, received.size());
        assertEquals(INVITATION_ID, received.get(0).getInvitationId(), "The id comes from the path");
        assertEquals(TOKEN, received.get(0).getToken(), "The token comes from the body, untransformed");
        assertEquals(List.of(JWT), receivedAuthorization, "The original Authorization is propagated");
    }

    @Test
    void reportsTheCurrentMembershipStatusOnReplay() {
        membershipStatus.set(MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED);
        for (int i = 0; i < 2; i++) {
            webClient.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
                .exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.data.membershipStatus").isEqualTo("SUSPENDED");
        }
        assertEquals(2, received.size());
    }

    @ParameterizedTest
    @CsvSource({
        "MEMBERSHIP_STATUS_ACTIVE,    ACTIVE",
        "MEMBERSHIP_STATUS_SUSPENDED, SUSPENDED",
        "MEMBERSHIP_STATUS_INACTIVE,  INACTIVE",
    })
    void mapsMembershipStatusesToSimpleNames(MembershipStatus proto, String rest) {
        assertEquals(rest, InvitationGatewayController.toRest(proto));
    }

    @Test
    void unknownEnumFromCompanyServiceIs500() {
        membershipStatus.set(MembershipStatus.MEMBERSHIP_STATUS_UNSPECIFIED);
        webClient.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isEqualTo(500).expectBody().jsonPath("$.success").isEqualTo(false);
    }

    @Test
    void responseContainsNoSecrets() {
        String body = new String(webClient.post().uri(URI).header("Authorization", JWT)
            .bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isOk().expectBody().returnResult().getResponseBody());

        assertFalse(body.contains(TOKEN));
        assertFalse(body.contains("recipient-token"));
        for (String forbidden : new String[] {"token", "hash", "cipher", "nonce", "aad", "key", "link", "http", "email"}) {
            assertFalse(body.toLowerCase().contains(forbidden), forbidden + " on " + body);
        }
    }

    @Test
    void missingAuthorizationIs401WithoutCallingCompanyService() {
        webClient.post().uri(URI).bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isUnauthorized()
            .expectHeader().valueEquals("Cache-Control", "no-store")
            .expectBody().jsonPath("$.success").isEqualTo(false).jsonPath("$.message").isEqualTo("Authentication required");
        webClient.post().uri(URI).header("Authorization", "  ").contentType(MediaType.APPLICATION_JSON)
            .bodyValue("{not json")
            .exchange().expectStatus().isUnauthorized();

        assertTrue(received.isEmpty());
        assertTrue(receivedAuthorization.isEmpty());
    }

    @Test
    void invalidJwtIs401() {
        webClient.post().uri(URI).header("Authorization", "Bearer expired").bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isUnauthorized()
            .expectBody().jsonPath("$.success").isEqualTo(false);
        assertTrue(received.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-es-uuid", "7b52d0d8-13dc-40a3-a227-784ce970de0", "7b52d0d813dc40a3a227784ce970de01", "1-2-3-4-5"})
    void invalidInvitationIdIs400(String id) {
        String details = expectValidationError("/invitations/" + id + "/accept", Map.of("token", TOKEN),
            "invitationId: Must be a valid UUID");
        assertFalse(details.contains(TOKEN));
    }

    @Test
    void withoutTokenTheRequestIsForwardedWithTheTokenAbsent() {
        webClient.post().uri(URI).header("Authorization", JWT).contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of())
            .exchange().expectStatus().isOk().expectHeader().valueEquals("Cache-Control", "no-store");
        assertEquals(1, received.size());
        assertFalse(received.get(0).hasToken(), "Absent, not empty");
    }

    @Test
    void emptyTokenIs400() {
        expectValidationError(URI, Map.of("token", ""), "token: Required");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "corto",
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB",     // 42
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABCD",   // 44
        " Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB",    // it is not trimmed
        "Ab+/0123456789abcdefghijklmnopqrstuvwxyzABC",    // Standard Base64
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB=",
        "                                           "})
    void malformedTokenIs400WithoutEchoingIt(String token) {
        String details = expectValidationError(URI, Map.of("token", token), "token: Invalid format");
        if (!token.isBlank()) {
            assertFalse(details.contains(token.strip()), details);
        }
    }

    @Test
    void tooLongTokenIs400WithoutEchoingIt() {
        String token = "A".repeat(5_000);
        String details = expectValidationError(URI, Map.of("token", token), "token: Invalid format");
        assertTrue(details.length() < 200, details);
    }

    @Test
    void unknownOrForbiddenFieldsAreRejected() {
        var body = new LinkedHashMap<String, Object>();
        body.put("token", TOKEN);
        for (String field : new String[] {"companyId", "userId", "email", "role", "membershipStatus", "invitationStatus",
                "acceptedBy", "acceptedAt", "tokenHash", "ownerId"}) {
            body.put(field, "x");
        }

        String details = expectValidationError(URI, body, "Field not allowed");
        for (String field : body.keySet()) {
            if (!field.equals("token")) {
                assertTrue(details.contains(field + ": Field not allowed"), details);
            }
        }
        assertFalse(details.contains(TOKEN));
    }

    @Test
    void nonTextTokenIsRejected() {
        String details = expectValidationError(URI, Map.of("token", List.of(TOKEN)), "token: Must be text");
        assertFalse(details.contains("Required"), details);
        assertFalse(details.contains(TOKEN));
    }

    @Test
    void tokenInQueryStringIsIgnoredAndNeverForwarded() {
        webClient.post().uri(URI + "?token=" + TOKEN).header("Authorization", JWT)
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of()).exchange().expectStatus().isOk();
        assertFalse(received.get(0).hasToken());
    }

    @Test
    void nonJsonContentTypeIs415WithApiResponse() {
        webClient.post().uri(URI).header("Authorization", JWT).contentType(MediaType.TEXT_PLAIN)
            .bodyValue("token=" + TOKEN)
            .exchange().expectStatus().isEqualTo(415)
            .expectBody().jsonPath("$.success").isEqualTo(false);
        assertTrue(received.isEmpty());
    }

    @Test
    void malformedOrMissingBodyIs400WithApiResponse() {
        for (String raw : new String[] {"{not json", "[]", "\"" + TOKEN + "\""}) {
            String body = new String(webClient.post().uri(URI).header("Authorization", JWT)
                .contentType(MediaType.APPLICATION_JSON).bodyValue(raw)
                .exchange().expectStatus().isBadRequest()
                .expectBody().jsonPath("$.success").isEqualTo(false).returnResult().getResponseBody());
            assertFalse(body.contains(TOKEN), body);
        }
        webClient.post().uri(URI).header("Authorization", JWT).contentType(MediaType.APPLICATION_JSON)
            .exchange().expectStatus().isBadRequest().expectBody().jsonPath("$.success").isEqualTo(false);
        assertTrue(received.isEmpty());
    }

    @Test
    void getIsNotSupported() {
        webClient.get().uri(URI).header("Authorization", JWT).exchange().expectStatus().isEqualTo(405);
        assertTrue(received.isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
        "INVALID_ARGUMENT,  400",
        "UNAUTHENTICATED,   401",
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

        var body = new String(webClient.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isEqualTo(http)
            .expectHeader().valueEquals("Cache-Control", "no-store")
            .expectBody().jsonPath("$.success").isEqualTo(false).returnResult().getResponseBody());

        if (code != Status.Code.INVALID_ARGUMENT) {
            assertFalse(body.contains("detalle interno"), "Only INVALID_ARGUMENT exposes its description: " + body);
        }
        assertFalse(body.contains(TOKEN));
    }

    @Test
    void invalidInvitationIsAUniformForbiddenWithoutDetails() {
        failWith.set(Status.PERMISSION_DENIED.withDescription("The invitation is not valid or belongs to another account"));

        webClient.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isForbidden()
            .expectBody()
            .jsonPath("$.message").isEqualTo("The request could not be processed")
            .jsonPath("$.data").doesNotExist();
    }

    @Test
    void expiredInvitationIs400WithTheSafeReason() {
        failWith.set(Status.INVALID_ARGUMENT.withDescription("The invitation expired"));

        webClient.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isBadRequest()
            .expectBody().jsonPath("$.data").isEqualTo("The invitation expired");
    }

    @Test
    void deadlineExceededIs504AndIsNotRetried() {
        silent = true;
        var slow = WebTestClient.bindToController(new InvitationGatewayController(
            new CompanyServiceClient(channel, Duration.ofMillis(200)), validation.getValidator())).webFilter(new ContractCheck()).build();

        slow.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
            .exchange().expectStatus().isEqualTo(504);

        assertEquals(1, received.size(), "No automatic retries");
    }

    @Test
    void doesNotBlockTheCallingThreadAndCancelsTheGrpcCallOnDispose() throws Exception {
        silent = true;
        var emitted = new AtomicReference<Object>();

        long started = System.nanoTime();
        var subscription = controller.acceptInvitation(INVITATION_ID, JWT,
                reactor.core.publisher.Mono.just(Map.<String, Object>of("token", TOKEN)))
            .subscribe(emitted::set);
        long elapsedMillis = (System.nanoTime() - started) / 1_000_000;

        assertTrue(elapsedMillis < 1_000, "subscribe returned in " + elapsedMillis + " ms");
        awaitTrue(() -> received.size() == 1);
        assertNull(emitted.get());

        subscription.dispose();
        assertTrue(cancelled.await(5, TimeUnit.SECONDS), "HTTP cancellation cancels the gRPC call");
        assertNull(emitted.get());
    }

    @Test
    void concurrentRequestsAreIndependent() {
        for (int i = 0; i < 5; i++) {
            webClient.post().uri(URI).header("Authorization", JWT).bodyValue(Map.of("token", TOKEN))
                .exchange().expectStatus().isOk();
        }
        assertEquals(5, received.size());
    }

    @Test
    void bodyToStringIsRedacted() {
        assertEquals("AcceptInvitationBody[token=REDACTED]", new AcceptInvitationBody(TOKEN).toString());
        assertFalse(java.io.Serializable.class.isAssignableFrom(AcceptInvitationBody.class));
    }

    private String expectValidationError(String uri, Map<String, ?> body, String expectedFragment) {
        var details = new AtomicReference<String>();
        webClient.post().uri(uri).header("Authorization", JWT).contentType(MediaType.APPLICATION_JSON).bodyValue(body)
            .exchange().expectStatus().isBadRequest()
            .expectHeader().valueEquals("Cache-Control", "no-store")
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
