package com.sanigest.security.grpc.tls;

import static com.sanigest.security.support.StringMethods.unary;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.security.grpc.tls.GrpcTlsProperties.Mode;

import io.grpc.CallOptions;
import io.grpc.ChannelCredentials;
import io.grpc.Grpc;
import io.grpc.InsecureChannelCredentials;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.ServerServiceDefinition;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.ClientCalls;
import io.grpc.stub.ServerCalls;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

/**
 * Real TLS and mTLS (Netty) with ephemeral certificates: validation of the chain, the hostname and the client
 * certificate.
 * There is no trust-all in any branch.
 */
class GrpcTransportCredentialsTest {

    private static final String METHOD = "sanigest.user.v1.UserService/GetCurrentUser";

    @TempDir
    static Path directory;
    static EphemeralPki ephemeralPki;
    static EphemeralPki rogue;
    static Path[] server;
    static Path[] otherHost;
    static Path[] client;
    static Path[] rogueClient;

    private Server running;
    private ManagedChannel channel;

    @BeforeAll
    static void pki() throws Exception {
        ephemeralPki = new EphemeralPki(directory, "sanigest-test-ca");
        rogue = new EphemeralPki(directory, "rogue-ca");
        server = ephemeralPki.issue("user-service", "dns:localhost,ip:127.0.0.1");
        otherHost = ephemeralPki.issue("other-host", "dns:other.internal");
        client = ephemeralPki.issue("company-service", "dns:company-service");
        rogueClient = rogue.issue("impostor", "dns:company-service");
    }

    @AfterEach
    void stop() throws Exception {
        if (channel != null) channel.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
        if (running != null) running.shutdownNow().awaitTermination(5, TimeUnit.SECONDS);
    }

    @Test
    void tlsWithATrustedCaAndMatchingHostnameWorks() throws Exception {
        start(new GrpcTlsProperties(Mode.TLS, server[0], server[1], ephemeralPki.caCertificate()));
        assertEquals("ok", call(GrpcTransportCredentials.channelCredentials(
            new GrpcTlsProperties(Mode.TLS, null, null, ephemeralPki.caCertificate()))));
    }

    @Test
    void anUntrustedCaIsRejected() throws Exception {
        start(new GrpcTlsProperties(Mode.TLS, server[0], server[1], ephemeralPki.caCertificate()));
        assertUnavailable(GrpcTransportCredentials.channelCredentials(new GrpcTlsProperties(Mode.TLS, null, null,
            rogue.caCertificate())));
    }

    @Test
    void aCertificateForAnotherHostnameIsRejected() throws Exception {
        start(new GrpcTlsProperties(Mode.TLS, otherHost[0], otherHost[1], ephemeralPki.caCertificate()));
        assertUnavailable(GrpcTransportCredentials.channelCredentials(new GrpcTlsProperties(Mode.TLS, null, null,
            ephemeralPki.caCertificate())));
    }

    @Test
    void aPlaintextClientCannotTalkToATlsServer() throws Exception {
        start(new GrpcTlsProperties(Mode.TLS, server[0], server[1], ephemeralPki.caCertificate()));
        assertUnavailable(InsecureChannelCredentials.create());
    }

    @Test
    void mutualTlsRequiresAClientCertificateSignedByTheTrustedCa() throws Exception {
        start(new GrpcTlsProperties(Mode.MUTUAL_TLS, server[0], server[1], ephemeralPki.caCertificate()));

        assertEquals("ok", call(GrpcTransportCredentials.channelCredentials(
            new GrpcTlsProperties(Mode.MUTUAL_TLS, client[0], client[1], ephemeralPki.caCertificate()))));
        assertUnavailable(GrpcTransportCredentials.channelCredentials(new GrpcTlsProperties(Mode.TLS, null, null,
            ephemeralPki.caCertificate())));
        assertUnavailable(GrpcTransportCredentials.channelCredentials(
            new GrpcTlsProperties(Mode.MUTUAL_TLS, rogueClient[0], rogueClient[1], ephemeralPki.caCertificate())));
    }

    @Test
    void productionProfilesRefusePlaintextButDevelopmentAllowsIt() {
        var prod = new MockEnvironment();
        prod.setActiveProfiles("prod");
        var production = new MockEnvironment();
        production.setActiveProfiles("docker", "production");

        assertThrows(IllegalStateException.class,
            () -> GrpcTransportCredentials.requireSecureOutsideDevelopment(GrpcTlsProperties.plaintext(), prod));
        assertThrows(IllegalStateException.class,
            () -> GrpcTransportCredentials.requireSecureOutsideDevelopment(GrpcTlsProperties.plaintext(), production));
        assertDoesNotThrow(() -> GrpcTransportCredentials.requireSecureOutsideDevelopment(
            new GrpcTlsProperties(Mode.TLS, server[0], server[1], ephemeralPki.caCertificate()), prod));
        assertDoesNotThrow(() -> GrpcTransportCredentials.requireSecureOutsideDevelopment(
            GrpcTlsProperties.plaintext(), new MockEnvironment()));
    }

    @Test
    void invalidConfigurationsFailAtStartupWithoutRevealingPaths() {
        assertThrows(IllegalArgumentException.class, () -> new GrpcTlsProperties(Mode.TLS, null, null, null));
        assertThrows(IllegalArgumentException.class,
            () -> new GrpcTlsProperties(Mode.MUTUAL_TLS, null, null, ephemeralPki.caCertificate()));
        assertThrows(IllegalArgumentException.class,
            () -> GrpcTransportCredentials.serverCredentials(new GrpcTlsProperties(Mode.TLS, null, null,
                ephemeralPki.caCertificate())));
        var missing = assertThrows(IllegalStateException.class, () -> GrpcTransportCredentials.channelCredentials(
            new GrpcTlsProperties(Mode.TLS, null, null, directory.resolve("no-existe.pem"))));
        assertFalse(missing.getMessage().contains("no-existe"));
        assertEquals(Mode.PLAINTEXT, new GrpcTlsProperties(Mode.PLAINTEXT, Path.of(""), Path.of(""), Path.of(""))
            .mode(), "Empty ${VAR:} paths are treated as absent");
    }

    private void start(GrpcTlsProperties tls) throws Exception {
        var definition = ServerServiceDefinition.builder("sanigest.user.v1.UserService")
            .addMethod(unary(METHOD), ServerCalls.asyncUnaryCall((String request,
                io.grpc.stub.StreamObserver<String> streamObserver) -> {
                streamObserver.onNext("ok");
                streamObserver.onCompleted();
            })).build();
        running = Grpc.newServerBuilderForPort(0, GrpcTransportCredentials.serverCredentials(tls))
            .addService(definition).build().start();
    }

    private String call(ChannelCredentials credentials) {
        channel = Grpc.newChannelBuilder("localhost:" + running.getPort(), credentials).build();
        return ClientCalls.blockingUnaryCall(channel, unary(METHOD), CallOptions.DEFAULT.withDeadlineAfter(10,
            TimeUnit.SECONDS), "r");
    }

    private void assertUnavailable(ChannelCredentials credentials) {
        var exception = assertThrows(StatusRuntimeException.class, () -> call(credentials));
        assertEquals(Status.Code.UNAVAILABLE, exception.getStatus().getCode(), String.valueOf(exception.getStatus()));
        channel.shutdownNow();
        channel = null;
    }
}
