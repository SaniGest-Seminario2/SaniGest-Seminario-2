package com.sanigest.security.identity;

import static com.sanigest.security.identity.ServiceAuthTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;
import com.sanigest.security.grpc.GrpcSecurityContext;
import com.sanigest.security.support.StringMethods;

import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.MethodDescriptor;
import io.grpc.Server;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.ServerCalls;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Incoming service authentication together with the user's, on a real in-process gRPC server. The operations are
 * delegated: they require both identities.
 */
class ServiceAuthenticationInterceptorTest {

    private static final String GET_CURRENT_USER = "sanigest.user.v1.UserService/GetCurrentUser";
    private static final String BOOTSTRAP_USER = "sanigest.user.v1.UserService/BootstrapUser";

    private final ServiceAuthTestSupport support = new ServiceAuthTestSupport();
    private final AtomicInteger handled = new AtomicInteger();
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws IOException {
        String name = "svc-" + UUID.randomUUID();
        var definition = ServerServiceDefinition.builder("sanigest.user.v1.UserService")
            .addMethod(method(GET_CURRENT_USER), ServerCalls.asyncUnaryCall(this::handle))
            .addMethod(method(BOOTSTRAP_USER), ServerCalls.asyncUnaryCall(this::handle))
            .build();
        // The last interceptor is the most external: the service one is evaluated first.
        server = InProcessServerBuilder.forName(name).directExecutor()
            .addService(ServerInterceptors.intercept(definition, new GrpcAuthenticationInterceptor(support.userDecoder()),
                new ServiceAuthenticationInterceptor(support.serviceDecoder(), userServiceMatrix())))
            .build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    private void handle(String request, io.grpc.stub.StreamObserver<String> observer) {
        handled.incrementAndGet();
        var service = GrpcSecurityContext.getServiceIdentity().orElseThrow();
        observer.onNext("service=" + service.clientId() + ",user=" + GrpcSecurityContext.getSubject());
        observer.onCompleted();
    }

    @Test
    void validServiceIdentityAndDelegatedUserReachTheService() {
        String result = call(GET_CURRENT_USER, support.serviceToken(GATEWAY, USER_SERVICE_AUDIENCE, USER_SCOPE),
            support.userToken("kc-user-1"));
        assertEquals("service=sanigest-gateway-service,user=kc-user-1", result);
    }

    @Test
    void eachCallerOnlyReachesTheMethodsOfItsMatrixRow() {
        String company = support.serviceToken(COMPANY, USER_SERVICE_AUDIENCE, USER_SCOPE);
        assertEquals("service=sanigest-company-service,user=kc-user-1",
            call(GET_CURRENT_USER, company, support.userToken("kc-user-1")));
        assertStatus(Status.Code.PERMISSION_DENIED, () -> call(BOOTSTRAP_USER, company, support.userToken("kc-user-1")));
    }

    @Test
    void missingServiceCredentialsAreRejectedEvenWithAValidUserToken() {
        // Direct gRPC access (without going through an authorized service) with a valid user JWT.
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER, null, support.userToken("kc-user-1")));
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER, "", support.userToken("kc-user-1")));
    }

    @Test
    void invalidServiceTokensAreRejected() {
        String user = support.userToken("kc-user-1");
        String foreign = support.sign(support.foreignKeys, builder -> builder.claim("azp", GATEWAY)
            .audience(List.of(USER_SERVICE_AUDIENCE)).claim("scope", USER_SCOPE).claim("typ", "Bearer"));
        String expired = support.sign(support.keys,
            builder -> builder.claim("azp", GATEWAY).audience(List.of(USER_SERVICE_AUDIENCE))
            .claim("scope", USER_SCOPE).claim("typ", "Bearer").issuedAt(Instant.now().minusSeconds(900))
            .expiresAt(Instant.now().minusSeconds(120)));
        String valid = support.serviceToken(GATEWAY, USER_SERVICE_AUDIENCE, USER_SCOPE);
        String tampered = valid.substring(0, valid.lastIndexOf('.') - 2) + "xx" + valid.substring(valid.lastIndexOf('.'));
        String otherIssuer = support.sign(support.keys, builder -> builder.issuer("http://evil.example/realms/sanigest")
            .claim("azp", GATEWAY).audience(List.of(USER_SERVICE_AUDIENCE)).claim("scope", USER_SCOPE).claim("typ", "Bearer"));
        String idToken = support.sign(support.keys,
            builder -> builder.claim("azp", GATEWAY).audience(List.of(USER_SERVICE_AUDIENCE))
            .claim("scope", USER_SCOPE).claim("typ", "ID"));

        for (String token : List.of(foreign, expired, tampered, otherIssuer, idToken, "no-es-un-jwt")) {
            assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER, token, user));
        }
        assertEquals(0, handled.get());
    }

    @Test
    void aServiceTokenForAnotherAudienceIsRejected() {
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER,
            support.serviceToken(GATEWAY, "sanigest-company-service", USER_SCOPE), support.userToken("kc-user-1")));
    }

    @Test
    void aMissingScopeIsDenied() {
        assertStatus(Status.Code.PERMISSION_DENIED, () -> call(GET_CURRENT_USER,
            support.serviceToken(GATEWAY, USER_SERVICE_AUDIENCE, "profile email"), support.userToken("kc-user-1")));
    }

    @Test
    void anUnknownCallerIsDenied() {
        assertStatus(Status.Code.PERMISSION_DENIED, () -> call(GET_CURRENT_USER,
            support.serviceToken("sanigest-notification-service", USER_SERVICE_AUDIENCE, USER_SCOPE),
            support.userToken("kc-user-1")));
    }

    @Test
    void aUserTokenCannotBeUsedAsServiceCredentials() {
        String user = support.userToken("kc-user-1");
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER, user, user));
    }

    @Test
    void aServiceTokenCannotBeUsedAsUserCredentials() {
        String service = support.serviceToken(GATEWAY, USER_SERVICE_AUDIENCE, USER_SCOPE);
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER, service, service));
    }

    @Test
    void delegatedOperationsRequireTheUserIdentity() {
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER,
            support.serviceToken(GATEWAY, USER_SERVICE_AUDIENCE, USER_SCOPE), null));
    }

    @Test
    void arbitraryIdentityMetadataIsIgnoredAndCannotImpersonate() {
        var forged = new Metadata();
        forged.put(Metadata.Key.of("x-service-name", Metadata.ASCII_STRING_MARSHALLER), GATEWAY);
        forged.put(Metadata.Key.of("x-user-id", Metadata.ASCII_STRING_MARSHALLER), UUID.randomUUID().toString());
        forged.put(Metadata.Key.of("x-forwarded-client", Metadata.ASCII_STRING_MARSHALLER), GATEWAY);
        // No service token: metadata does not authenticate.
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER, null, null, forged));
        // With a valid service token but no user: a userId in metadata does not replace it.
        assertStatus(Status.Code.UNAUTHENTICATED, () -> call(GET_CURRENT_USER,
            support.serviceToken(COMPANY, USER_SERVICE_AUDIENCE, USER_SCOPE), null, forged));
        // A service does not acquire another's permissions by declaring itself to be it.
        assertStatus(Status.Code.PERMISSION_DENIED, () -> call(BOOTSTRAP_USER,
            support.serviceToken(COMPANY, USER_SERVICE_AUDIENCE, USER_SCOPE), support.userToken("kc-user-1"), forged));
        assertEquals(0, handled.get());
    }

    // ---------------------------------------------------------------------------------------------------------

    private String call(String method, String serviceToken, String userToken) {
        return call(method, serviceToken, userToken, new Metadata());
    }

    private String call(String method, String serviceToken, String userToken, Metadata extra) {
        var headers = new Metadata();
        headers.merge(extra);
        if (serviceToken != null) {
            headers.put(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION, "Bearer " + serviceToken);
        }
        if (userToken != null) {
            headers.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer " + userToken);
        }
        var intercepted = io.grpc.ClientInterceptors.intercept(channel, MetadataUtils.newAttachHeadersInterceptor(headers));
        return ClientCalls.blockingUnaryCall(intercepted, method(method), io.grpc.CallOptions.DEFAULT, "req");
    }

    private static void assertStatus(Status.Code expected, Runnable call) {
        var exception = assertThrows(StatusRuntimeException.class, call::run);
        assertEquals(expected, exception.getStatus().getCode());
        assertFalse(String.valueOf(exception.getStatus().getDescription()).contains("eyJ"),
            "The error does not repeat the token");
    }

    static MethodDescriptor<String, String> method(String fullName) {
        return StringMethods.unary(fullName);
    }
}
