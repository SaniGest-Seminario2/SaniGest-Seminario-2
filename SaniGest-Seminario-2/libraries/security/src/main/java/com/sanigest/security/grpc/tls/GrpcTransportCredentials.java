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
 * Credenciales de transporte gRPC a partir de {@link GrpcTlsProperties}. La validación de la cadena y del hostname
 * es la de gRPC (no hay TrustManager propio ni trust-all). Los ficheros se leen al crear las credenciales: rotar un
 * certificado exige reiniciar (o recrear el canal/servidor); ver docs/grpc-tls.md.
 */
public final class GrpcTransportCredentials {

    private GrpcTransportCredentials() {}

    /** Un servicio con perfil {@code prod}/{@code production} no arranca con gRPC en texto plano. */
    public static void requireSecureOutsideDevelopment(GrpcTlsProperties tls, Environment environment) {
        if (tls.mode() == GrpcTlsProperties.Mode.PLAINTEXT && environment.matchesProfiles("prod | production")) {
            throw new IllegalStateException(
                "gRPC sin TLS no está permitido con el perfil de producción (sanigest.grpc.tls.mode=PLAINTEXT)");
        }
    }

    public static ServerCredentials server(GrpcTlsProperties tls) {
        try {
            return switch (tls.mode()) {
                case PLAINTEXT -> InsecureServerCredentials.create();
                case TLS -> serverBuilder(tls).build();
                case MUTUAL_TLS -> serverBuilder(tls)
                    .trustManager(readable(tls.trustCertificates(), "trust-certificates").toFile())
                    .clientAuth(TlsServerCredentials.ClientAuth.REQUIRE)
                    .build();
            };
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudieron leer los certificados gRPC del servidor", e);
        }
    }

    public static ChannelCredentials channel(GrpcTlsProperties tls) {
        try {
            return switch (tls.mode()) {
                case PLAINTEXT -> InsecureChannelCredentials.create();
                case TLS -> TlsChannelCredentials.newBuilder()
                    .trustManager(readable(tls.trustCertificates(), "trust-certificates").toFile()).build();
                case MUTUAL_TLS -> TlsChannelCredentials.newBuilder()
                    .trustManager(readable(tls.trustCertificates(), "trust-certificates").toFile())
                    .keyManager(readable(tls.certificateChain(), "certificate-chain").toFile(),
                        readable(tls.privateKey(), "private-key").toFile())
                    .build();
            };
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudieron leer los certificados gRPC del cliente", e);
        }
    }

    private static TlsServerCredentials.Builder serverBuilder(GrpcTlsProperties tls) {
        if (tls.certificateChain() == null || tls.privateKey() == null) {
            throw new IllegalArgumentException("El servidor gRPC con TLS necesita certificate-chain y private-key");
        }
        try {
            return TlsServerCredentials.newBuilder().keyManager(
                readable(tls.certificateChain(), "certificate-chain").toFile(),
                readable(tls.privateKey(), "private-key").toFile());
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudieron leer los certificados gRPC del servidor", e);
        }
    }

    private static Path readable(Path path, String name) {
        Objects.requireNonNull(path, name);
        if (!Files.isReadable(path)) {
            // Solo el nombre de la propiedad: la ruta puede revelar la estructura de secretos del despliegue.
            throw new IllegalStateException("No se puede leer el fichero de sanigest.grpc.tls." + name);
        }
        return path;
    }
}
