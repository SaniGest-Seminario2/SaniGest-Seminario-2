package com.sanigest.gateway.controllers.user;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.user.v1.ChangePasswordRequest;
import com.sanigest.contract.user.v1.ChangePasswordResponse;
import com.sanigest.contract.user.v1.UpdateCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.gateway.filter.CorrelationIdWebFilter;
import com.sanigest.gateway.openapi.ContractCheck;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.user.UserServiceClient;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** PATCH /users/me and POST /users/me/password against a simulated gRPC User Service. */
class UserGatewayControllerTest {

    private static final Timestamp AT = Timestamp.newBuilder().setSeconds(1_797_256_800L).build();
    private final List<UpdateCurrentUserRequest> received = new CopyOnWriteArrayList<>();
    private final List<ChangePasswordRequest> passwords = new CopyOnWriteArrayList<>();
    private volatile Status failure;
    private GrpcServer server;
    private GrpcClient channel;
    private WebTestClient webClient;

    @BeforeEach
    void start() throws Exception {
        var backend = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void changePassword(ChangePasswordRequest request, StreamObserver<ChangePasswordResponse> observer) {
                passwords.add(request);
                observer.onNext(ChangePasswordResponse.getDefaultInstance());
                observer.onCompleted();
            }

            @Override
            public void updateCurrentUser(UpdateCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                received.add(request);
                if (failure != null) {
                    observer.onError(failure.asRuntimeException());
                    return;
                }
                var user = UserResponse.newBuilder().setCreatedAt(AT).setUpdatedAt(AT).setId("u1").setFirstName("Ana").setStatus(UserStatus.ACTIVE);
                if (!request.getPhone().isEmpty()) {
                    user.setPhone(request.getPhone());
                }
                observer.onNext(user.build());
                observer.onCompleted();
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(), backend);
        server.start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        webClient = WebTestClient.bindToController(new UserGatewayController(new UserServiceClient(channel,
            Duration.ofSeconds(5))))
            .webFilter(new ContractCheck(), new CorrelationIdWebFilter())
            .build();
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    private WebTestClient.ResponseSpec patch(String json) {
        return webClient.patch().uri("/users/me").header("Authorization", "Bearer token")
            .contentType(MediaType.APPLICATION_JSON).bodyValue(json).exchange();
    }

    @Test
    void updatesThePhone() {
        patch("{\"phone\":\" 809-555-0100 \"}").expectStatus().isOk().expectBody()
            .jsonPath("$.data.id").isEqualTo("u1")
            .jsonPath("$.data.phone").isEqualTo("809-555-0100");
        assertEquals("809-555-0100", received.getFirst().getPhone());
    }

    @Test
    void nullRemovesThePhone() {
        patch("{\"phone\":null}").expectStatus().isOk().expectBody().jsonPath("$.data.phone").isEmpty();
        assertEquals("", received.getFirst().getPhone());
        assertTrue(received.getFirst().hasPhone());
        assertTrue(!received.getFirst().hasLocale());
    }

    @Test
    void theLocaleAloneLeavesThePhoneUntouched() {
        patch("{\"locale\":\"en-US\"}").expectStatus().isOk();
        assertEquals("en-US", received.getFirst().getLocale());
        assertTrue(!received.getFirst().hasPhone());
    }

    @Test
    void nullGoesBackToTheCompanyLanguage() {
        patch("{\"locale\":null}").expectStatus().isOk();
        assertTrue(received.getFirst().hasLocale());
        assertEquals("", received.getFirst().getLocale());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "[]", "{", "{\"locale\":1}", "{\"phone\":8095550100}",
        "{\"phone\":\"809-555-0100\",\"email\":\"x@example.com\"}"})
    void invalidBodiesNeverReachTheService(String json) {
        patch(json).expectStatus().isBadRequest();
        assertTrue(received.isEmpty());
    }

    private WebTestClient.ResponseSpec password(String json) {
        return webClient.post().uri("/users/me/password").header("Authorization", "Bearer token")
            .contentType(MediaType.APPLICATION_JSON).bodyValue(json).exchange();
    }

    @Test
    void forwardsPasswordsWithoutTrimmingThem() {
        password("{\"currentPassword\":\" a \",\"newPassword\":\"nueva-123456 \"}").expectStatus().isOk()
            .expectBody().jsonPath("$.data").isEmpty();
        assertEquals(" a ", passwords.getFirst().getCurrentPassword());
        assertEquals("nueva-123456 ", passwords.getFirst().getNewPassword());
    }

    @ParameterizedTest
    @ValueSource(strings = {"{}", "{\"currentPassword\":\"a\"}", "{\"currentPassword\":\"a\",\"newPassword\":1}",
        "{\"currentPassword\":\"a\",\"newPassword\":\"b\",\"userId\":\"x\"}"})
    void invalidPasswordBodiesNeverReachTheService(String json) {
        password(json).expectStatus().isBadRequest();
        assertTrue(passwords.isEmpty());
    }

    @Test
    void withoutAuthorizationIs401() {
        webClient.patch().uri("/users/me").contentType(MediaType.APPLICATION_JSON).bodyValue("{\"phone\":null}")
            .exchange().expectStatus().isUnauthorized();
        assertTrue(received.isEmpty());
    }

    @Test
    void serviceValidationKeepsTheFieldDetail() {
        failure = Status.INVALID_ARGUMENT.withDescription("phone: invalidPhone");
        patch("{\"phone\":\"1\"}").expectStatus().isBadRequest().expectBody()
            .jsonPath("$.data").isEqualTo("phone: Must be a valid phone number (10 digits starting with 809, 829 or 849, or an international number with + and the country code)");
    }
}
