package com.sanigest.grpc.user;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

class UserServiceClientTest {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    @Test
    void blockingGetCurrentUserSendsAuthorizationAndReturnsResponse() throws Exception {
        var received = new AtomicReference<String>();
        var service = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                observer.onNext(UserResponse.newBuilder().setId("user-1").build());
                observer.onCompleted();
            }
        };
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(
                ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                received.set(headers.get(AUTHORIZATION));
                return next.startCall(call, headers);
            }
        };

        try (var server = new GrpcServer(0, InsecureServerCredentials.create(),
                ServerInterceptors.intercept(service, capture))) {
            server.start();
            try (var channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
                var client = new UserServiceClient(channel, Duration.ofSeconds(5));

                assertEquals("user-1", client.getCurrentUser("Bearer token").getId());
                assertEquals("Bearer token", received.get());
                assertThrows(NullPointerException.class, () -> client.getCurrentUser(null));
            }
        }
    }

    @Test
    void blockingGetCurrentUserIsBoundedByDeadline() throws Exception {
        var service = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                // Nunca responde: la llamada debe terminar por deadline.
            }
        };

        try (var server = new GrpcServer(0, InsecureServerCredentials.create(), service)) {
            server.start();
            try (var channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
                var client = new UserServiceClient(channel, Duration.ofMillis(200));

                var error = assertThrows(StatusRuntimeException.class, () -> client.getCurrentUser("Bearer token"));
                assertEquals(Status.Code.DEADLINE_EXCEEDED, error.getStatus().getCode());
            }
        }
    }
}
