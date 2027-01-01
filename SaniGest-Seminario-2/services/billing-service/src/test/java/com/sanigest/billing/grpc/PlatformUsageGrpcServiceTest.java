package com.sanigest.billing.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.billing.repository.InvoiceQuotaRepository;
import com.sanigest.billing.utils.facade.PlatformUsageFacade;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesRequest;
import com.sanigest.contract.billing.v1.CountIssuedInvoicesResponse;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.grpc.GrpcClient;
import com.sanigest.grpc.GrpcServer;
import com.sanigest.grpc.billing.PlatformUsageServiceClient;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;

import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ServerInterceptors;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.stream.LongStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class PlatformUsageGrpcServiceTest {

    private final InvoiceQuotaRepository quota = mock(InvoiceQuotaRepository.class);
    private final CurrentUserResolver currentUser = mock(CurrentUserResolver.class);
    private GrpcServer server;
    private GrpcClient channel;

    @BeforeEach
    void start() throws Exception {
        server = new GrpcServer(0, InsecureServerCredentials.create(), ServerInterceptors.intercept(
            new PlatformUsageGrpcService(new PlatformUsageFacade(quota, currentUser)), new GrpcAuthenticationInterceptor(token -> {
                var jwt = Jwt.withTokenValue(token).header("alg", "RS256").subject("s").issuer("http://keycloak.test");
                if (token.startsWith("admin")) jwt.claim("realm_access", Map.of("roles", List.of("PLATFORM_ADMIN")));
                if (token.endsWith("otp")) jwt.claim("amr", List.of("otp"));
                return jwt.build();
            }))).start();
        channel = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create());
        when(quota.issuedThisMonth(any())).thenReturn(Map.of(2L, 12));
    }

    @AfterEach
    void stop() {
        channel.close();
        server.close();
    }

    @Test
    void returnsTheCountToThePlatformRole() throws Exception {
        assertEquals(Map.of(2L, 12), count("admin-otp", 2, 3).get(5, TimeUnit.SECONDS).getIssuedMap());
        verify(quota).issuedThisMonth(List.of(2L, 3L));
    }

    @Test
    void deniesAnyoneElseAndASuspendedAccount() {
        assertEquals(Status.Code.PERMISSION_DENIED, failure(count("owner-otp", 2)));
        assertEquals(Status.Code.PERMISSION_DENIED, failure(count("admin", 2)));
        when(currentUser.resolve("Bearer admin-otp")).thenThrow(CommonErrors.accountInactive());
        assertEquals(Status.Code.PERMISSION_DENIED, failure(count("admin-otp", 2)));
        verifyNoInteractions(quota);
    }

    @Test
    void boundsTheNumberOfCompanies() {
        assertEquals(Status.Code.INVALID_ARGUMENT, failure(count("admin-otp")));
        assertEquals(Status.Code.INVALID_ARGUMENT, failure(count("admin-otp", LongStream.rangeClosed(1, 101).toArray())));
    }

    private CompletableFuture<CountIssuedInvoicesResponse> count(String token, long... companyIds) {
        var request = CountIssuedInvoicesRequest.newBuilder();
        LongStream.of(companyIds).forEach(request::addCompanyIds);
        var result = new CompletableFuture<CountIssuedInvoicesResponse>();
        new PlatformUsageServiceClient(channel, Duration.ofSeconds(5)).countIssuedInvoices(request.build(),
            "Bearer " + token, new StreamObserver<>() {
                @Override public void onNext(CountIssuedInvoicesResponse value) { result.complete(value); }
                @Override public void onError(Throwable error) { result.completeExceptionally(error); }
                @Override public void onCompleted() {}
            });
        return result;
    }

    private static Status.Code failure(CompletableFuture<?> call) {
        var error = assertThrows(ExecutionException.class, () -> call.get(5, TimeUnit.SECONDS));
        return ((StatusRuntimeException) error.getCause()).getStatus().getCode();
    }
}
