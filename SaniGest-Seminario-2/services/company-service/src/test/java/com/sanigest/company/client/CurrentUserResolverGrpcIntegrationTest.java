package com.sanigest.company.client;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.errors.mappers.ErrorMapper;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.user.UserServiceClient;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;

import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;

import java.net.ServerSocket;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

/**
 * Real flow: client → [Company: GrpcAuthenticationInterceptor + CurrentUserResolver] → [fake User Service].
 */
class CurrentUserResolverGrpcIntegrationTest {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    private static final String INTERNAL_ID = "550e8400-e29b-41d4-a716-446655440000";
    private static final String KEYCLOAK_SUBJECT = "keycloak-subject-123";

    @Test
    void propagatesOriginalJwtAndResolvesInternalId() throws Exception {
        var received = new AtomicReference<String>();
        var userService = userService(observer -> {
            observer.onNext(UserResponse.newBuilder().setId(INTERNAL_ID).setEmail("carlos@example.com")
                .setEmailVerified(true).setStatus(UserStatus.ACTIVE).build());
            observer.onCompleted();
        });

        try (var users = start(ServerInterceptors.intercept(userService, captureAuthorization(received)))) {
            var response = callCompany(users.port(), Duration.ofSeconds(5));

            assertEquals("Bearer valid-token", received.get());
            assertEquals(INTERNAL_ID, response.getOwnerId());
            assertNotEquals(KEYCLOAK_SUBJECT, response.getOwnerId());
        }
    }

    @Test
    void preservesUserServiceErrorCodes() throws Exception {
        var userService = userService(observer ->
            observer.onError(Status.NOT_FOUND.withDescription("User not found").asRuntimeException()));

        try (var users = start(userService.bindService())) {
            var error = assertThrows(StatusRuntimeException.class,
                () -> callCompany(users.port(), Duration.ofSeconds(5)));
            assertEquals(Status.Code.NOT_FOUND, error.getStatus().getCode());
        }
    }

    @Test
    void reportsUnavailableWhenUserServiceIsDown() throws Exception {
        int closedPort;
        try (var socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        var error = assertThrows(StatusRuntimeException.class, () -> callCompany(closedPort, Duration.ofSeconds(5)));
        assertEquals(Status.Code.UNAVAILABLE, error.getStatus().getCode());
    }

    @Test
    void reportsDeadlineExceededWhenUserServiceDoesNotAnswer() throws Exception {
        var userService = userService(observer -> { /* never responds */ });

        try (var users = start(userService.bindService())) {
            var error = assertThrows(StatusRuntimeException.class,
                () -> callCompany(users.port(), Duration.ofMillis(300)));
            assertEquals(Status.Code.DEADLINE_EXCEEDED, error.getStatus().getCode());
        }
    }

    /** Calls a test Company service that only resolves the identity and returns it as ownerId. */
    private static CompanyResponse callCompany(int userServicePort, Duration timeout) throws Exception {
        try (var userChannel = new GrpcClient("localhost:" + userServicePort, InsecureChannelCredentials.create());
             var company = start(ServerInterceptors.intercept(
                 probe(new CurrentUserResolver(new UserServiceClient(userChannel, timeout))),
                 new GrpcAuthenticationInterceptor(decoder())));
             var companyChannel = new GrpcClient("localhost:" + company.port(), InsecureChannelCredentials.create())) {

            var metadata = new Metadata();
            metadata.put(AUTHORIZATION, "Bearer valid-token");
            return CompanyServiceGrpc.newBlockingStub(companyChannel.channel())
                .withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata))
                .createCompany(CreateCompanyRequest.getDefaultInstance());
        }
    }

    private static BindableService probe(CurrentUserResolver resolver) {
        return new CompanyServiceGrpc.CompanyServiceImplBase() {
            @Override
            public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
                try {
                    var identity = resolver.resolve();
                    observer.onNext(CompanyResponse.newBuilder().setOwnerId(identity.userId().toString()).build());
                    observer.onCompleted();
                } catch (Exception exception) {
                    observer.onError(ErrorMapper.toGrpc(exception));
                }
            }
        };
    }

    private static UserServiceGrpc.UserServiceImplBase userService(Consumer<StreamObserver<UserResponse>> answer) {
        return new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                answer.accept(observer);
            }
        };
    }

    private static ServerInterceptor captureAuthorization(AtomicReference<String> received) {
        return new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(
                ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                received.set(headers.get(AUTHORIZATION));
                return next.startCall(call, headers);
            }
        };
    }

    private static JwtDecoder decoder() {
        var decoder = mock(JwtDecoder.class);
        when(decoder.decode("valid-token")).thenReturn(Jwt.withTokenValue("valid-token")
            .header("alg", "none")
            .issuer("http://localhost:8080/realms/sanigest")
            .subject(KEYCLOAK_SUBJECT)
            .issuedAt(Instant.now())
            .expiresAt(Instant.now().plusSeconds(60))
            .build());
        return decoder;
    }

    private static GrpcServer start(ServerServiceDefinition service) throws Exception {
        return new GrpcServer(0, InsecureServerCredentials.create(), service).start();
    }
}
