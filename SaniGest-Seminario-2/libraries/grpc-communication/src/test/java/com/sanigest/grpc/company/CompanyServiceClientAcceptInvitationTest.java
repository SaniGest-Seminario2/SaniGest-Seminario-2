package com.sanigest.grpc.company;

import static org.junit.jupiter.api.Assertions.*;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.CompanyServiceGrpc;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;

import io.grpc.*;
import io.grpc.stub.ServerCallStreamObserver;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** AcceptInvitation against a local gRPC server: metadata, untouched token, deadline, cancellation and no retries. */
class CompanyServiceClientAcceptInvitationTest {

    private static final Metadata.Key<String> AUTHORIZATION =
        Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER);
    /** Synthetic token with the generated format (43 URL-safe Base64 characters, uppercase, '-' and '_'). */
    private static final String TOKEN = "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABC";
    private static final String INVITATION_ID = "7b52d0d8-13dc-40a3-a227-784ce970de01";

    private final List<String> receivedAuthorization = Collections.synchronizedList(new ArrayList<>());
    private final List<Long> receivedDeadlineMillis = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger acceptCalls = new AtomicInteger();
    private final CountDownLatch cancelled = new CountDownLatch(1);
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

    @Test
    void sendsRequestWithTheExactTokenAuthorizationAndDeadline() throws Exception {
        var response = accept(client(Duration.ofSeconds(5)), request(), "Bearer recipient").get(5, TimeUnit.SECONDS);

        assertEquals(INVITATION_ID, backend.last.getInvitationId());
        assertEquals(TOKEN, backend.last.getToken(), "The token is not transformed");
        assertEquals(List.of("Bearer recipient"), receivedAuthorization);
        long remaining = receivedDeadlineMillis.get(0);
        assertTrue(remaining > 0 && remaining <= 5_000, "It must apply the configured deadline: " + remaining);

        assertEquals(INVITATION_ID, response.getInvitationId());
        assertEquals(MembershipStatus.MEMBERSHIP_STATUS_ACTIVE, response.getMembershipStatus());
        assertEquals(InvitationStatus.INVITATION_STATUS_ACCEPTED, response.getInvitationStatus());
        assertEquals(1_797_256_800L, response.getAcceptedAt().getSeconds());
    }

    @Test
    void reusesTheSameChannelAndEachCallCarriesItsOwnJwt() throws Exception {
        var client = client(Duration.ofSeconds(5));
        var channel = channelOwner.channel();

        accept(client, request(), "Bearer a").get(5, TimeUnit.SECONDS);
        accept(client, request(), "Bearer b").get(5, TimeUnit.SECONDS);

        assertSame(channel, channelOwner.channel());
        assertEquals(List.of("Bearer a", "Bearer b"), receivedAuthorization);
    }

    @Test
    void propagatesErrorsWithoutRetrying() {
        for (var status : new Status[] {Status.PERMISSION_DENIED.withDescription("La invitación no es válida"),
                Status.UNAVAILABLE, Status.ALREADY_EXISTS}) {
            backend.failWith = status;
            int before = acceptCalls.get();

            var error = assertThrows(Exception.class,
                () -> accept(client(Duration.ofSeconds(5)), request(), "Bearer t").get(5, TimeUnit.SECONDS));

            assertEquals(status.getCode(), Status.fromThrowable(error.getCause()).getCode());
            assertEquals(before + 1, acceptCalls.get(), "A write is not retried: " + status.getCode());
        }
    }

    @Test
    void deadlineExceededWhenServerDoesNotAnswer() {
        backend.silent = true;

        var error = assertThrows(Exception.class,
            () -> accept(client(Duration.ofMillis(200)), request(), "Bearer t").get(5, TimeUnit.SECONDS));

        assertEquals(Status.Code.DEADLINE_EXCEEDED, Status.fromThrowable(error.getCause()).getCode());
        assertEquals(1, acceptCalls.get());
    }

    @Test
    void cancellingTheCallerContextCancelsTheCall() throws Exception {
        backend.silent = true;
        var result = new CompletableFuture<AcceptInvitationResponse>();
        Context.CancellableContext context = Context.current().withCancellation();

        context.run(() -> client(Duration.ofSeconds(30)).acceptInvitation(request(), "Bearer t", observer(result)));
        awaitTrue(() -> acceptCalls.get() == 1);
        context.cancel(null);

        assertTrue(cancelled.await(5, TimeUnit.SECONDS), "The server observes the cancellation");
        var error = assertThrows(Exception.class, () -> result.get(5, TimeUnit.SECONDS));
        assertEquals(Status.Code.CANCELLED, Status.fromThrowable(error.getCause()).getCode());
    }

    @Test
    void authorizationIsRequired() {
        var client = client(Duration.ofSeconds(5));
        assertThrows(NullPointerException.class, () -> client.acceptInvitation(request(), null, observer(new CompletableFuture<>())));
        assertEquals(0, acceptCalls.get());
    }

    @Test
    void createCompanyAndCreateInvitationAreUnchanged() throws Exception {
        var client = client(Duration.ofSeconds(5));
        var company = new CompletableFuture<CompanyResponse>();
        client.createCompany(CreateCompanyRequest.newBuilder().setName("Acme").build(), "Bearer c", observer(company));
        var invitation = new CompletableFuture<CompanyInvitationResponse>();
        client.createInvitation(CreateInvitationRequest.newBuilder().setCompanyId(3).build(), "Bearer i", observer(invitation));

        assertEquals(42, company.get(5, TimeUnit.SECONDS).getId());
        assertEquals(3, invitation.get(5, TimeUnit.SECONDS).getCompanyId());
        assertEquals(0, acceptCalls.get());
    }

    private CompanyServiceClient client(Duration timeout) {
        return new CompanyServiceClient(channelOwner, timeout);
    }

    private static AcceptInvitationRequest request() {
        return AcceptInvitationRequest.newBuilder().setInvitationId(INVITATION_ID).setToken(TOKEN).build();
    }

    private static CompletableFuture<AcceptInvitationResponse> accept(CompanyServiceClient client,
            AcceptInvitationRequest request, String authorization) {
        var result = new CompletableFuture<AcceptInvitationResponse>();
        client.acceptInvitation(request, authorization, observer(result));
        return result;
    }

    private static <T> StreamObserver<T> observer(CompletableFuture<T> result) {
        return new StreamObserver<>() {
            @Override public void onNext(T value) { result.complete(value); }
            @Override public void onError(Throwable throwable) { result.completeExceptionally(throwable); }
            @Override public void onCompleted() { }
        };
    }

    private static void awaitTrue(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) fail("Condition not reached");
            Thread.sleep(10);
        }
    }

    private final class FakeCompanyService extends CompanyServiceGrpc.CompanyServiceImplBase {
        volatile AcceptInvitationRequest last;
        volatile Status failWith;
        volatile boolean silent;

        @Override
        public void acceptInvitation(AcceptInvitationRequest request, StreamObserver<AcceptInvitationResponse> observer) {
            acceptCalls.incrementAndGet();
            last = request;
            ((ServerCallStreamObserver<AcceptInvitationResponse>) observer).setOnCancelHandler(cancelled::countDown);
            if (silent) return;
            if (failWith != null) {
                observer.onError(failWith.asRuntimeException());
                return;
            }
            observer.onNext(AcceptInvitationResponse.newBuilder()
                .setInvitationId(request.getInvitationId())
                .setMembershipId("c76aa160-a12f-40ec-a93c-b305fc93dd01")
                .setCompanyId(10)
                .setUserId("16e6b328-d953-4ebc-a277-c301a0ac182d")
                .setRole(CompanyRole.COMPANY_ROLE_ACCOUNTANT)
                .setMembershipStatus(MembershipStatus.MEMBERSHIP_STATUS_ACTIVE)
                .setInvitationStatus(InvitationStatus.INVITATION_STATUS_ACCEPTED)
                .setAcceptedAt(Timestamp.newBuilder().setSeconds(1_797_256_800L))
                .build());
            observer.onCompleted();
        }

        @Override
        public void createInvitation(CreateInvitationRequest request, StreamObserver<CompanyInvitationResponse> observer) {
            observer.onNext(CompanyInvitationResponse.newBuilder().setCompanyId(request.getCompanyId()).build());
            observer.onCompleted();
        }

        @Override
        public void createCompany(CreateCompanyRequest request, StreamObserver<CompanyResponse> observer) {
            observer.onNext(CompanyResponse.newBuilder().setId(42).setName(request.getName()).build());
            observer.onCompleted();
        }
    }
}
