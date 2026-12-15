package com.sanigest.grpc;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.user.v1.GetCurrentUserRequest;
import com.sanigest.contract.user.v1.UserResponse;
import com.sanigest.contract.user.v1.UserServiceGrpc;

import io.grpc.Context;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class CorrelationIdTest {

    private final AtomicReference<String> seen = new AtomicReference<>();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws Exception {
        String name = InProcessServerBuilder.generateName();
        var service = new UserServiceGrpc.UserServiceImplBase() {
            @Override
            public void getCurrentUser(GetCurrentUserRequest request, StreamObserver<UserResponse> observer) {
                seen.set(CorrelationId.current());
                observer.onNext(UserResponse.getDefaultInstance());
                observer.onCompleted();
            }
        };
        server = InProcessServerBuilder.forName(name).directExecutor()
            .addService(ServerInterceptors.intercept(service, CorrelationId.serverInterceptor())).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor()
            .intercept(CorrelationId.clientInterceptor()).build();
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void propagatesAValidCorrelationIdFromTheCallerContext() throws Exception {
        String id = "3f1d2c4b-aaaa-4bbb-8ccc-123456789abc";
        Context.current().withValue(CorrelationId.CONTEXT_KEY, id)
            .call(() -> UserServiceGrpc.newBlockingStub(channel).getCurrentUser(GetCurrentUserRequest.getDefaultInstance()));
        assertEquals(id, seen.get());
    }

    @Test
    void serverGeneratesOneWhenMissingOrInvalid() throws Exception {
        UserServiceGrpc.newBlockingStub(channel).getCurrentUser(GetCurrentUserRequest.getDefaultInstance());
        assertTrue(CorrelationId.isValid(seen.get()));

        Context.current().withValue(CorrelationId.CONTEXT_KEY, "bad value\nwith newline")
            .call(() -> UserServiceGrpc.newBlockingStub(channel).getCurrentUser(GetCurrentUserRequest.getDefaultInstance()));
        assertTrue(CorrelationId.isValid(seen.get()));
        assertFalse(seen.get().contains("bad"));
    }

    @Test
    void validationRejectsInjectionAndOversizedValues() {
        assertFalse(CorrelationId.isValid(null));
        assertFalse(CorrelationId.isValid("short"));
        assertFalse(CorrelationId.isValid("a".repeat(65)));
        assertFalse(CorrelationId.isValid("abc def ghi"));
        assertFalse(CorrelationId.isValid("abcdefgh\r\nX-Injected: 1"));
        assertTrue(CorrelationId.isValid("req-12345678"));
        assertEquals("req-12345678", CorrelationId.sanitizeOrGenerate("req-12345678"));
        assertNotEquals("x y", CorrelationId.sanitizeOrGenerate("x y"));
    }
}
