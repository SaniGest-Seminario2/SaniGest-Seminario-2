package com.sanigest.security.grpc.tls;

import io.grpc.ChannelCredentials;
import io.grpc.InsecureChannelCredentials;
import io.grpc.InsecureServerCredentials;
import io.grpc.ServerCredentials;
import io.grpc.TlsChannelCredentials;
import io.grpc.TlsServerCredentials;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Objects;

import org.springframework.core.env.Environment;

/**
 * gRPC transport credentials from {@link GrpcTlsProperties}. Chain and hostname validation is gRPC's (there is no
 * custom TrustManager or trust-all). The files are read when creating the credentials: rotating a certificate
 * requires restarting (or recreating the channel/server); see docs/grpc-tls.md.
 */
public final class GrpcTransportCredentials {

    private GrpcTransportCredentials() {}

    /** A service with the {@code prod}/{@code production} profile does not start with plaintext gRPC. */
    public static void requireSecureOutsideDevelopment(GrpcTlsProperties tls, Environment environment) {
        if (tls.mode() == GrpcTlsProperties.Mode.PLAINTEXT && environment.matchesProfiles("prod | production")) {
            throw new IllegalStateException(
                "gRPC without TLS is not allowed with the production profile (sanigest.grpc.tls.mode=PLAINTEXT)");
        }
    }

    public static ServerCredentials serverCredentials(GrpcTlsProperties tls) {
        try {
            return switch (tls.mode()) {
                case PLAINTEXT -> InsecureServerCredentials.create();
                case TLS -> serverBuilder(tls).build();
                case MUTUAL_TLS -> serverBuilder(tls)
                    .trustManager(requireReadable(tls.trustCertificates(), "trust-certificates").toFile())
                    .clientAuth(TlsServerCredentials.ClientAuth.REQUIRE)
                    .build();
            };
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not read the server's gRPC certificates", exception);
        }
    }

    public static ChannelCredentials channelCredentials(GrpcTlsProperties tls) {
        try {
            return switch (tls.mode()) {
                case PLAINTEXT -> InsecureChannelCredentials.create();
                case TLS -> TlsChannelCredentials.newBuilder()
                    .trustManager(requireReadable(tls.trustCertificates(), "trust-certificates").toFile()).build();
                case MUTUAL_TLS -> TlsChannelCredentials.newBuilder()
                    .trustManager(requireReadable(tls.trustCertificates(), "trust-certificates").toFile())
                    .keyManager(requireReadable(tls.certificateChain(), "certificate-chain").toFile(),
                        requireReadable(tls.privateKey(), "private-key").toFile())
                    .build();
            };
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not read the client's gRPC certificates", exception);
        }
    }

    private static TlsServerCredentials.Builder serverBuilder(GrpcTlsProperties tls) {
        if (tls.certificateChain() == null || tls.privateKey() == null) {
            throw new IllegalArgumentException("The gRPC server with TLS needs certificate-chain and private-key");
        }
        try {
            return TlsServerCredentials.newBuilder().keyManager(
                requireReadable(tls.certificateChain(), "certificate-chain").toFile(),
                requireReadable(tls.privateKey(), "private-key").toFile());
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not read the server's gRPC certificates", exception);
        }
    }

    private static Path requireReadable(Path path, String name) {
        Objects.requireNonNull(path, name);
        if (!Files.isReadable(path)) {
            // Only the property name: the path may reveal the structure of the deployment's secrets.
            throw new IllegalStateException("Cannot read the file of sanigest.grpc.tls." + name);
        }
        return path;
    }
}
