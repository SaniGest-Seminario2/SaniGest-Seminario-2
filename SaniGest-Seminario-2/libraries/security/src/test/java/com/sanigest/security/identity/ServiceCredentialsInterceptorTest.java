package com.sanigest.security.identity;

import static com.sanigest.security.identity.ServiceAuthenticationInterceptorTest.method;
import static org.junit.jupiter.api.Assertions.*;

import io.grpc.CallOptions;
import io.grpc.ClientInterceptors;
import io.grpc.ManagedChannel;
import io.grpc.Metadata;
import io.grpc.Server;
import io.grpc.ServerCall;
import io.grpc.ServerCallHandler;
import io.grpc.ServerInterceptor;
import io.grpc.ServerInterceptors;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The service credential goes out with every call; without a token no call goes out. */
class ServiceCredentialsInterceptorTest {

    private static final String METHOD = "sanigest.user.v1.UserService/GetCurrentUser";

    private final List<String> received = Collections.synchronizedList(new ArrayList<>());
    private Server server;
    private ManagedChannel channel;

    @BeforeEach
    void start() throws Exception {
        String name = "out-" + UUID.randomUUID();
        ServerInterceptor capture = new ServerInterceptor() {
            @Override
            public <Q, R> ServerCall.Listener<Q> interceptCall(ServerCall<Q, R> call, Metadata headers,
                    ServerCallHandler<Q, R> next) {
                received.add(headers.get(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION));
                return next.startCall(call, headers);
            }
        };
        var definition = ServerServiceDefinition.builder("sanigest.user.v1.UserService")
            .addMethod(method(METHOD), ServerCalls.asyncUnaryCall((String request,
                io.grpc.stub.StreamObserver<String> streamObserver) -> {
                streamObserver.onNext("ok");
                streamObserver.onCompleted();
            })).build();
        server = InProcessServerBuilder.forName(name).directExecutor()
            .addService(ServerInterceptors.intercept(definition, capture)).build().start();
        channel = InProcessChannelBuilder.forName(name).directExecutor().build();
    }

    @AfterEach
    void stop() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    void attachesTheServiceTokenAndReplacesAnyForgedValue() {
        var provider = new StubProvider("service-token");
        var forged = new Metadata();
        forged.put(ServiceAuthenticationInterceptor.SERVICE_AUTHORIZATION, "Bearer forjado");

        var intercepted = ClientInterceptors.intercept(channel, new ServiceCredentialsInterceptor(provider.provider),
            io.grpc.stub.MetadataUtils.newAttachHeadersInterceptor(forged));
        assertEquals("ok", ClientCalls.blockingUnaryCall(intercepted, method(METHOD), CallOptions.DEFAULT, "r"));

        assertEquals(List.of("Bearer service-token"), received);
    }

    @Test
    void failsClosedWhenNoTokenCanBeObtained() {
        var provider = new StubProvider(null);
        var intercepted = ClientInterceptors.intercept(channel, new ServiceCredentialsInterceptor(provider.provider));

        var exception = assertThrows(StatusRuntimeException.class,
            () -> ClientCalls.blockingUnaryCall(intercepted, method(METHOD), CallOptions.DEFAULT, "r"));

        assertEquals(Status.Code.UNAVAILABLE, exception.getStatus().getCode());
        assertTrue(received.isEmpty(), "The call did not reach the server");
    }

    /** Real provider against a nonexistent endpoint (null) or a single-token HTTP server. */
    private static final class StubProvider {
        final ServiceTokenProvider provider;

        StubProvider(String token) {
            if (token == null) {
                provider = new ServiceTokenProvider(new ServiceClientProperties("c", "s",
                    URI.create("http://127.0.0.1:9/token"), Duration.ofSeconds(60), Duration.ofMillis(300)),
                    HttpClient.newHttpClient(), Clock.systemUTC());
                return;
            }
            try {
                var server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
                server.createContext("/token", exchange -> {
                    byte[] body = ("{\"access_token\":\"" + token + "\",\"token_type\":\"Bearer\",\"expires_in\":300}")
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8);
                    exchange.sendResponseHeaders(200, body.length);
                    exchange.getResponseBody().write(body);
                    exchange.close();
                });
                server.start();
                provider = new ServiceTokenProvider(new ServiceClientProperties("c", "s",
                    URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/token"), Duration.ofSeconds(60),
                    Duration.ofSeconds(5)), HttpClient.newHttpClient(), Clock.systemUTC());
                provider.getToken();
                server.stop(0);
            } catch (java.io.IOException exception) {
                throw new IllegalStateException(exception);
            }
        }
    }
}
