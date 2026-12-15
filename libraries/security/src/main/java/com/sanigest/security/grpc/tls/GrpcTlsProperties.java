package com.sanigest.security.grpc.tls;

import java.nio.file.Path;
import java.util.Objects;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Seguridad de transporte de gRPC entre servicios.
 * <ul>
 *   <li>{@code PLAINTEXT}: sin cifrado. Solo para desarrollo local en la red de Docker; con el perfil {@code prod} o
 *       {@code production} el servicio no arranca (ver {@link GrpcTransportCredentials#requireSecureOutsideDevelopment}).</li>
 *   <li>{@code TLS}: el servidor presenta {@code certificateChain}/{@code privateKey}; el cliente valida la cadena con
 *       {@code trustCertificates} y el nombre del host (verificación de hostname de gRPC/Netty, sin desactivar).</li>
 *   <li>{@code MUTUAL_TLS}: además el servidor exige certificado de cliente firmado por {@code trustCertificates}.</li>
 * </ul>
 * Rutas a ficheros PEM montados como secretos; nunca certificados privados en el repositorio. Sin trust-all.
 */
@ConfigurationProperties("sanigest.grpc.tls")
public record GrpcTlsProperties(@DefaultValue("PLAINTEXT") Mode mode, Path certificateChain, Path privateKey,
                                Path trustCertificates) {

    public enum Mode { PLAINTEXT, TLS, MUTUAL_TLS }

    public GrpcTlsProperties {
        Objects.requireNonNull(mode, "sanigest.grpc.tls.mode");
        // ${VAR:} sin valor llega como ruta vacía: se trata como ausente.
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
