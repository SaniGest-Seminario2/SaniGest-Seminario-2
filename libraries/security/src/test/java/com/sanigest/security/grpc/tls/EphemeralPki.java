package com.sanigest.security.grpc.tls;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * PKI efímera para pruebas: una CA y certificados firmados por ella, generados con {@code keytool} del JDK en un
 * directorio temporal y exportados a PEM. Validez de un día; nada se guarda en el repositorio.
 */
final class EphemeralPki {

    private static final String PASSWORD = "ephemeral-test";

    private final Path dir;
    private final String caAlias;

    EphemeralPki(Path dir, String caName) throws Exception {
        this.dir = dir;
        this.caAlias = caName;
        keytool("-genkeypair", "-alias", caAlias, "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=" + caName,
            "-ext", "bc:c", "-validity", "1", "-keystore", store(caAlias).toString(), "-storetype", "PKCS12",
            "-storepass", PASSWORD, "-keypass", PASSWORD);
        keytool("-exportcert", "-rfc", "-alias", caAlias, "-keystore", store(caAlias).toString(), "-storepass", PASSWORD,
            "-file", caCertificate().toString());
    }

    Path caCertificate() {
        return dir.resolve(caAlias + "-ca.pem");
    }

    /** Certificado de hoja firmado por esta CA, con los SAN dados; devuelve {cadena PEM, clave PEM}. */
    Path[] issue(String name, String subjectAltNames) throws Exception {
        Path keystore = store(name);
        keytool("-genkeypair", "-alias", name, "-keyalg", "RSA", "-keysize", "2048", "-dname", "CN=" + name,
            "-validity", "1", "-keystore", keystore.toString(), "-storetype", "PKCS12", "-storepass", PASSWORD,
            "-keypass", PASSWORD);
        Path csr = dir.resolve(name + ".csr");
        keytool("-certreq", "-alias", name, "-keystore", keystore.toString(), "-storepass", PASSWORD, "-file", csr.toString());
        Path signed = dir.resolve(name + ".pem");
        keytool("-gencert", "-rfc", "-alias", caAlias, "-keystore", store(caAlias).toString(), "-storepass", PASSWORD,
            "-infile", csr.toString(), "-outfile", signed.toString(), "-validity", "1", "-ext", "SAN=" + subjectAltNames,
            "-ext", "EKU=serverAuth,clientAuth");
        Path chain = dir.resolve(name + "-chain.pem");
        Files.writeString(chain, Files.readString(signed) + Files.readString(caCertificate()));

        var ks = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keystore)) {
            ks.load(in, PASSWORD.toCharArray());
        }
        PrivateKey key = (PrivateKey) ks.getKey(name, PASSWORD.toCharArray());
        Path keyPem = dir.resolve(name + "-key.pem");
        Files.writeString(keyPem, pem("PRIVATE KEY", key.getEncoded()));
        return new Path[] {chain, keyPem};
    }

    private Path store(String alias) {
        return dir.resolve(alias + ".p12");
    }

    private static String pem(String type, byte[] der) {
        return "-----BEGIN " + type + "-----\n"
            + Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII)).encodeToString(der)
            + "\n-----END " + type + "-----\n";
    }

    private static void keytool(String... args) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        if (!process.waitFor(60, TimeUnit.SECONDS) || process.exitValue() != 0) {
            throw new IOException("keytool falló: " + output);
        }
    }
}
