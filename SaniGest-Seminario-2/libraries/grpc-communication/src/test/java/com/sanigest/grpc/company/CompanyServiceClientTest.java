package com.sanigest.grpc.company;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;

import io.grpc.*;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** CreateInvitation against a local gRPC server: metadata, deadline, shared channel and no retries. */
class CompanyServiceClientTest {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);

    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final List<Long> receivedDeadlineMillis = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger invitationCalls = new AtomicInteger();
    private final FakeCompanyService backend = new FakeCompanyService();

    private GrpcServer server;
    private GrpcClient channelOwner;

    @BeforeEach
    void start() throws Exception {
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers, ServerCallHandler<Q, R> next) {
                receivedAuthorization.add(headers.get(AUTHORIZATION));
                Deadline deadline = Context.current().getDeadline();
                receivedDeadlineMillis.add(deadline == null ? -1 : deadline.timeRemaining(TimeUnit.MILLISECONDS));
                return next.startCall(call, headers);
            }
        };
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(backend, capture));
        server.start();
        channelOwner = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
    }

    @AfterEach
    void stop() {
        channelOwner.close();
        server.close();
    }

    private CompanyServiceClient client(Duration timeout) {
        return new CompanyServiceClient(channelOwner, timeout);
    }

    @Test
    void createInvitationSendsRequestAuthorizationAndDeadlineAndReturnsResponse() throws Exception {
        var request = CreateInvitationRequest.newBuilder().setCompanyId(10).setEmail("accountant@example.com")
            .setRole(CompanyRole.COMPANY_ROLE_ACCOUNTANT).build();

        var response = call(client(Duration.ofSeconds(5)), request, "Bearer token-1").get(5, TimeUnit.SECONDS);

        assertEquals(request, backend.lastInvitation);
        assertEquals("inv-1", response.getId());
        assertEquals(InvitationStatus.INVITATION_STATUS_PENDING, response.getStatus());
        assertEquals(List.of("Bearer token-1"), receivedAuthorization);
        long remaining = receivedDeadlineMillis.get(0);
        assertTrue(remaining > 0 && remaining <= 5_000, "It must apply the configured deadline: " + remaining);
    }

    @Test
    void reusesTheSameChannelForEveryCall() throws Exception {
        var client = client(Duration.ofSeconds(5));
        var channel = channelOwner.channel();

        call(client, CreateInvitationRequest.newBuilder().setCompanyId(1).build(), "Bearer a").get(5, TimeUnit.SECONDS);
        call(client, CreateInvitationRequest.newBuilder().setCompanyId(2).build(), "Bearer b").get(5, TimeUnit.SECONDS);

        assertSame(channel, channelOwner.channel());
        assertEquals(List.of("Bearer a", "Bearer b"), receivedAuthorization, "Each call carries its own JWT");
    }

    @Test
    void propagatesServerErrorsWithoutRetrying() {
        backend.failWith = Status.ALREADY_EXISTS.withDescription("duplicada");

        var error = assertThrows(Exception.class,
            () -> call(client(Duration.ofSeconds(5)), CreateInvitationRequest.getDefaultInstance(), "Bearer t")
                .get(5, TimeUnit.SECONDS));

        var status = Status.fromThrowable(error.getCause());
        assertEquals(Status.Code.ALREADY_EXISTS, status.getCode());
        assertEquals("duplicada", status.getDescription());
        assertEquals(1, invitationCalls.get(), "A write is not retried");
    }

    @Test
    void unavailableIsNotRetriedEither() {
        backend.failWith = Status.UNAVAILABLE;

        var error = assertThrows(Exception.class,
            () -> call(client(Duration.ofSeconds(5)), CreateInvitationRequest.getDefaultInstance(), "Bearer t")
                .get(5, TimeUnit.SECONDS));

        assertEquals(Status.Code.UNAVAILABLE, Status.fromThrowable(error.getCause()).getCode());
        assertEquals(1, invitationCalls.get());
    }

    @Test
    void deadlineExceededWhenServerDoesNotAnswer() {
        backend.silent = true;

        var error = assertThrows(Exception.class,
            () -> call(client(Duration.ofMillis(200)), CreateInvitationRequest.getDefaultInstance(), "Bearer t")
                .get(5, TimeUnit.SECONDS));

        assertEquals(Status.Code.DEADLINE_EXCEEDED, Status.fromThrowable(error.getCause()).getCode());
        assertEquals(1, invitationCalls.get());
    }

    @Test
    void authorizationIsRequired() {
        var client = client(Duration.ofSeconds(5));
        assertThrows(NullPointerException.class,
            () -> client.createInvitation(CreateInvitationRequest.getDefaultInstance(), null, new NoopObserver<>()));
        assertEquals(0, invitationCalls.get());
    }

    @Test
    void createCompanyStillWorksWithTheSameAuthorizationStrategy() throws Exception {
        var result = new CompletableFuture<CompanyResponse>();
        client(Duration.ofSeconds(5)).createCompany(CreateCompanyRequest.newBuilder().setName("Acme").build(), "Bearer c",
            observer(result));

        assertEquals(42, result.get(5, TimeUnit.SECONDS).getId());
        assertEquals(List.of("Bearer c"), receivedAuthorization);
        assertTrue(receivedDeadlineMillis.get(0) > 0);
    }

    private static CompletableFuture<CompanyInvitationResponse> call(CompanyServiceClient client,
            CreateInvitationRequest request, String authorization) {
        var result = new CompletableFuture<CompanyInvitationResponse>();
        client.createInvitation(request, authorization, observer(result));
        return result;
    }

    private static <T> StreamObserver<T> observer(CompletableFuture<T> result) {
        return new StreamObserver<>() {
            @Override public void onNext(T value) { result.complete(value); }
            @Override public void onError(Throwable throwable) { result.completeExceptionally(throwable); }
            @Override public void onCompleted() { }
        };
    }

    private static final class NoopObserver<T> implements StreamObserver<T> {
        @Override public void onNext(T value) { }
        @Override public void onError(Throwable throwable) { }
        @Override public void onCompleted() { }
    }

    private final class FakeCompanyService extends CompanyServiceGrpc.CompanyServiceImplBase {
        volatile CreateInvitationRequest lastInvitation;
        volatile Status failWith;
        volatile boolean silent;

        @Override
        public void createInvitation(CreateInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
            invitationCalls.incrementAndGet();
            lastInvitation = request;
            if (silent) return;
            if (failWith != null) {
                observer.onError(failWith.asRuntimeException());
                return;
            }
            observer.onNext(CompanyInvitationResponse.newBuilder().setId("inv-1").setCompanyId(request.getCompanyId())
                .setStatus(InvitationStatus.INVITATION_STATUS_PENDING).build());
            observer.onCompleted();
        }

        @Override
        public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
            observer.onNext(CompanyResponse.newBuilder().setId(42).setName(request.getName()).build());
            observer.onCompleted();
        }
    }
}
