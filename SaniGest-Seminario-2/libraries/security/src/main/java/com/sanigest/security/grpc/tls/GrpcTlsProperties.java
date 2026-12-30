package com.sanigest.security.grpc.tls;

import java.nio.file.Path;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Transport security of gRPC between services.
 * <ul>
 *   <li>{@code PLAINTEXT}: unencrypted. Only for local development on the Docker network; with the {@code prod} or
 *       {@code production} profile the service does not start (see
 *       {@link GrpcTransportCredentials#requireSecureOutsideDevelopment}).</li>
 *   <li>{@code TLS}: the server presents {@code certificateChain}/{@code privateKey}; the client validates the chain with
 *       {@code trustCertificates} and the host name (gRPC/Netty hostname verification, not disabled).</li>
 *   <li>{@code MUTUAL_TLS}: the server also requires a client certificate signed by {@code trustCertificates}.</li>
 * </ul>
 * Paths to PEM files mounted as secrets; never private certificates in the repository. No trust-all.
 */
@ConfigurationProperties("sanigest.grpc.tls")
public record GrpcTlsProperties(@DefaultValue("PLAINTEXT") Mode mode, Path certificateChain, Path privateKey,
                                Path trustCertificates) {

    public enum Mode { PLAINTEXT, TLS, MUTUAL_TLS }

    public GrpcTlsProperties {
        Objects.requireNonNull(mode, "sanigest.grpc.tls.mode");
        // ${VAR:} without a value arrives as an empty path: it is treated as absent.
        certificateChain = blankToNull(certificateChain);
        privateKey = blankToNull(privateKey);
        trustCertificates = blankToNull(trustCertificates);
        if (mode != Mode.PLAINTEXT && trustCertificates == null) {
            throw new IllegalArgumentException("sanigest.grpc.tls.trust-certificates es obligatorio con " + mode);
        }
        if (mode == Mode.MUTUAL_TLS && (certificateChain == null || privateKey == null)) {
            throw new IllegalArgumentException(
                "sanigest.grpc.tls.certificate-chain y private-key son obligatorios con MUTUAL_TLS");
        }
    }

    private static Path blankToNull(Path path) {
        return path == null || path.toString().isBlank() ? null : path;
    }

    public static GrpcTlsProperties plaintext() {
        return new GrpcTlsProperties(Mode.PLAINTEXT, null, null, null);
    }
}
