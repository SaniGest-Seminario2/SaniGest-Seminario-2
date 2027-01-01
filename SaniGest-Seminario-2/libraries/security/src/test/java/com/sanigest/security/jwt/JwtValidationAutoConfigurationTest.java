package com.sanigest.security.jwt;

import static org.junit.jupiter.api.Assertions.*;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidationException;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

/**
 * Checks the real wiring: the {@code JwtDecoder} that Spring Boot autoconfigures (the same one the services and
 * {@code GrpcAuthenticationInterceptor} use) includes {@link AccessTokenValidator}. It is configured with
 * {@code public-key-location} so as not to depend on the network; the {@code jwk-set-uri} path uses the same
 * autoconfiguration {@code getValidator()}.
 */
class JwtValidationAutoConfigurationTest {

    @TempDir Path directory;

    @Test
    void autoConfiguredDecoderEnforcesAudienceAndTokenType() throws Exception {
        KeyPair keys = keyPair();
        Path publicKeyFile = directory.resolve("public.pem");
        Files.writeString(publicKeyFile, "-----BEGIN PUBLIC KEY-----\n"
            + Base64.getMimeEncoder().encodeToString(keys.getPublic().getEncoded()) + "\n-----END PUBLIC KEY-----\n");

        new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(OAuth2ResourceServerAutoConfiguration.class))
            .withUserConfiguration(JwtValidationConfig.class)
            .withPropertyValues("spring.security.oauth2.resourceserver.jwt.public-key-location=file:" + publicKeyFile)
            .run(context -> {
                JwtDecoder decoder = context.getBean(JwtDecoder.class);
                assertEquals("sub-1", decoder.decode(token(keys, "sanigest-api", "Bearer")).getSubject());
                assertThrows(JwtValidationException.class, () -> decoder.decode(token(keys, "account", "Bearer")));
                assertThrows(JwtValidationException.class, () -> decoder.decode(token(keys, "sanigest-api", "ID")));
            });
    }

    @Test
    void audienceCanBeOverriddenButNotBlank() {
        new ApplicationContextRunner()
            .withUserConfiguration(JwtValidationConfig.class)
            .withPropertyValues("sanigest.security.jwt.audience=otra-api")
            .run(context -> assertEquals("otra-api", context.getBean(AccessTokenValidator.class).audience()));
        new ApplicationContextRunner()
            .withUserConfiguration(JwtValidationConfig.class)
            .withPropertyValues("sanigest.security.jwt.audience= ")
            .run(context -> assertNotNull(context.getStartupFailure()));
    }

    private static String token(KeyPair keys, String audience, String type) {
        var signingKey = new RSAKey.Builder((RSAPublicKey) keys.getPublic())
            .privateKey((RSAPrivateKey) keys.getPrivate())
            .keyID("k").build();
        var claims = JwtClaimsSet.builder().subject("sub-1").audience(List.of(audience)).claim("typ", type)
            .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300)).build();
        return new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(signingKey)))
            .encode(JwtEncoderParameters.from(JwsHeader.with(SignatureAlgorithm.RS256).build(), claims)).getTokenValue();
    }

    private static KeyPair keyPair() throws Exception {
        var generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        return generator.generateKeyPair();
    }
}
