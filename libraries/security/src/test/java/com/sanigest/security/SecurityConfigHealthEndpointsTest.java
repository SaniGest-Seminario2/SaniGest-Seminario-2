package com.sanigest.security;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import com.sanigest.security.jwt.JwtValidationConfig;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import java.util.List;
import java.util.function.Consumer;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Política HTTP efectiva de {@link SecurityConfig} sobre un servidor real con Actuator: solo los GET de salud
 * (health, liveness, readiness) quedan abiertos; el resto exige un JWT válido (firma e issuer).
 * <p>
 * Los endpoints administrativos se EXPONEN a propósito en esta prueba (configuración errónea simulada) para
 * demostrar que la regla de seguridad, y no solo la exposición, impide el acceso anónimo.
 */
@SpringBootTest(
    classes = SecurityConfigHealthEndpointsTest.TestApplication.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "management.endpoints.web.exposure.include=health,info,env,beans,configprops,loggers,mappings,threaddump,heapdump",
        "management.endpoint.health.probes.enabled=true",
        "management.endpoint.health.show-details=never",
        "management.endpoint.health.show-components=never"
    })
class SecurityConfigHealthEndpointsTest {

    private static final String ISSUER = "https://issuer.test/realms/sanigest";
    private static final String AUDIENCE = "sanigest-api";
    private static final KeyPair TRUSTED_KEYS = rsaKeyPair();
    private static final KeyPair FOREIGN_KEYS = rsaKeyPair();

    private static final String[] SENSITIVE_ACTUATOR_PATHS = {
        "/actuator", "/actuator/info", "/actuator/env", "/actuator/beans", "/actuator/configprops",
        "/actuator/loggers", "/actuator/mappings", "/actuator/threaddump", "/actuator/heapdump",
        "/actuator/shutdown", "/actuator/health/ping", "/actuator/health/livenessState"
    };

    @LocalServerPort private int port;

    private final HttpClient http = HttpClient.newHttpClient();

    @Test
    void healthProbesAreAvailableWithoutJwt() throws Exception {
        for (String path : SecurityConfig.PUBLIC_HEALTH_ENDPOINTS) {
            var response = send(get(path));
            assertEquals(200, response.statusCode(), path);
            assertTrue(response.body().contains("\"status\":\"UP\""), path + " -> " + response.body());
            assertTrue(response.headers().firstValue("Content-Type").orElse("").contains("json"), path);
        }
    }

    @Test
    void healthResponsesDoNotRevealInternalDetails() throws Exception {
        for (String path : SecurityConfig.PUBLIC_HEALTH_ENDPOINTS) {
            String body = send(get(path)).body().toLowerCase();
            for (String forbidden : new String[] {"components", "details", "jdbc", "password", "token", "secret"}) {
                assertFalse(body.contains(forbidden), path + " expone '" + forbidden + "': " + body);
            }
        }
    }

    @Test
    void nonGetMethodsOnHealthEndpointsRequireAuthentication() throws Exception {
        for (String path : SecurityConfig.PUBLIC_HEALTH_ENDPOINTS) {
            var post = send(HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.noBody()).build());
            assertEquals(401, post.statusCode(), "POST " + path);
            var delete = send(HttpRequest.newBuilder(uri(path)).DELETE().build());
            assertEquals(401, delete.statusCode(), "DELETE " + path);
        }
    }

    @Test
    void administrativeActuatorEndpointsRequireAuthentication() throws Exception {
        for (String path : SENSITIVE_ACTUATOR_PATHS) {
            var response = send(get(path));
            assertEquals(401, response.statusCode(), path);
            // Respuesta del entry point compartido (ApiResponse de error), nunca el contenido del endpoint.
            assertTrue(response.body().contains("\"success\":false"), path + " -> " + response.body());
        }
        var shutdown = send(HttpRequest.newBuilder(uri("/actuator/shutdown"))
            .POST(HttpRequest.BodyPublishers.noBody()).build());
        assertEquals(401, shutdown.statusCode());
    }

    @Test
    void businessEndpointsStillRequireAuthentication() throws Exception {
        var anonymous = send(get("/business"));
        assertEquals(401, anonymous.statusCode());
        assertTrue(anonymous.headers().firstValue("WWW-Authenticate").orElse("").startsWith("Bearer"));
        assertEquals(401, send(HttpRequest.newBuilder(uri("/business"))
            .POST(HttpRequest.BodyPublishers.noBody()).build()).statusCode());
    }

    @Test
    void invalidJwtsAreRejected() throws Exception {
        assertEquals(401, send(withToken("/business", "no-es-un-jwt")).statusCode(), "token mal formado");
        assertEquals(401, send(withToken("/business", token(FOREIGN_KEYS, ISSUER, Instant.now().plusSeconds(300))))
            .statusCode(), "firma de otra clave");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, "https://otro-issuer.test",
            Instant.now().plusSeconds(300)))).statusCode(), "issuer distinto");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, Instant.now().minusSeconds(600))))
            .statusCode(), "token expirado");
        assertEquals(401, send(withToken("/actuator/env", "no-es-un-jwt")).statusCode());
    }

    /** Reglas de SaniGest (audiencia, tipo y sujeto) además de firma, issuer y vigencia. */
    @Test
    void tokensThatAreNotSaniGestAccessTokensAreRejected() throws Exception {
        Instant exp = Instant.now().plusSeconds(300);
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, exp,
            c -> c.audience(List.of("account")).claim("azp", "sanigest-postman")))).statusCode(),
            "aud=account aunque azp sea un cliente de SaniGest");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, exp,
            c -> c.claims(m -> m.remove("aud"))))).statusCode(), "sin audiencia");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, exp,
            c -> c.claim("typ", "ID")))).statusCode(), "ID token usado como access token");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, exp,
            c -> c.claim("typ", "Refresh")))).statusCode(), "refresh token usado como access token");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, exp,
            c -> c.claims(m -> m.remove("sub"))))).statusCode(), "sin sujeto");
        assertEquals(401, send(withToken("/business", token(TRUSTED_KEYS, ISSUER, exp,
            c -> c.notBefore(Instant.now().plusSeconds(600))))).statusCode(), "nbf en el futuro");
        assertEquals(401, send(withToken("/business", hmacToken(exp))).statusCode(), "algoritmo HS256 no permitido");
    }

    @Test
    void validJwtStillAuthenticatesBusinessEndpoints() throws Exception {
        var response = send(withToken("/business", token(TRUSTED_KEYS, ISSUER, Instant.now().plusSeconds(300))));
        assertEquals(200, response.statusCode());
        assertEquals("ok", response.body());
        // Stateless: ninguna respuesta crea sesión HTTP.
        assertTrue(response.headers().allValues("Set-Cookie").isEmpty(), "no debe crear sesión");
    }

    private HttpRequest get(String path) {
        return HttpRequest.newBuilder(uri(path)).GET().build();
    }

    private HttpRequest withToken(String path, String token) {
        return HttpRequest.newBuilder(uri(path)).header("Authorization", "Bearer " + token).GET().build();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private HttpResponse<String> send(HttpRequest request) throws Exception {
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String token(KeyPair keys, String issuer, Instant expiresAt) {
        return token(keys, issuer, expiresAt, c -> {});
    }

    private static String token(KeyPair keys, String issuer, Instant expiresAt, Consumer<JwtClaimsSet.Builder> custom) {
        var jwk = new RSAKey.Builder((RSAPublicKey) keys.getPublic())
            .privateKey((RSAPrivateKey) keys.getPrivate())
            .keyID("test-key")
            .build();
        var encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        var claims = JwtClaimsSet.builder()
            .issuer(issuer)
            .subject("4f1c2b8e-0000-4000-8000-000000000001")
            .issuedAt(expiresAt.minusSeconds(900))
            .expiresAt(expiresAt)
            .audience(List.of(AUDIENCE))
            .claim("typ", "Bearer");
        custom.accept(claims);
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(),
            claims.build())).getTokenValue();
    }

    /** Access token válido en todo salvo el algoritmo: HMAC con una clave compartida (como un refresh de Keycloak). */
    private static String hmacToken(Instant expiresAt) {
        byte[] secret = "0123456789abcdef0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        var jwk = new com.nimbusds.jose.jwk.OctetSequenceKey.Builder(secret).keyID("hmac").build();
        JwtEncoder encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
        var claims = JwtClaimsSet.builder().issuer(ISSUER).subject("4f1c2b8e-0000-4000-8000-000000000001")
            .issuedAt(expiresAt.minusSeconds(900)).expiresAt(expiresAt).audience(List.of(AUDIENCE))
            .claim("typ", "Bearer").build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
            .getTokenValue();
    }

    private static KeyPair rsaKeyPair() {
        try {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @SpringBootConfiguration
    @EnableAutoConfiguration
    @Import({SecurityConfig.class, BusinessController.class})
    static class TestApplication {

        /** Igual que en los servicios: firma RSA (solo RS256), issuer, vigencia y reglas SaniGest. Sin red ni Keycloak. */
        @Bean
        JwtDecoder jwtDecoder() {
            var decoder = NimbusJwtDecoder.withPublicKey((RSAPublicKey) TRUSTED_KEYS.getPublic()).build();
            decoder.setJwtValidator(JwtValidationConfig.accessTokenValidator(ISSUER, AUDIENCE));
            return decoder;
        }
    }

    @RestController
    static class BusinessController {

        @GetMapping("/business")
        String read() {
            return "ok";
        }

        @PostMapping("/business")
        String write() {
            return "ok";
        }
    }
}
