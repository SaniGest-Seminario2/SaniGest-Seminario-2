package com.sanigest.company.security;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.io.ByteArrayOutputStream;
import java.io.NotSerializableException;
import java.io.ObjectOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.HashSet;
import java.util.HexFormat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Comprueba formato, determinismo del hash y que el secreto no se filtre. Que varias generaciones
 * produzcan valores distintos no demuestra seguridad criptográfica: esta se apoya en SecureRandom y en
 * los 256 bits de entropía.
 */
class InvitationTokenGeneratorTest {

    private final InvitationTokenGenerator generator = new InvitationTokenGenerator();

    @Test
    void generatesUrlSafeBase64TokenOf32BytesWithoutPadding() {
        var token = generator.generate();

        assertEquals(43, token.rawToken().length());
        assertTrue(token.rawToken().matches("[A-Za-z0-9_-]{43}"), "Solo alfabeto Base64 URL-safe");
        assertFalse(token.rawToken().contains("="));
        assertEquals(32, Base64.getUrlDecoder().decode(token.rawToken()).length);
    }

    @Test
    void hashIsLowercaseHexSha256OfTheToken() throws Exception {
        var token = generator.generate();

        assertTrue(token.tokenHash().matches("[0-9a-f]{64}"));
        var expected = HexFormat.of().formatHex(
            MessageDigest.getInstance("SHA-256").digest(token.rawToken().getBytes(StandardCharsets.US_ASCII)));
        assertEquals(expected, token.tokenHash());
        assertNotEquals(token.rawToken(), token.tokenHash());
    }

    /** El consumidor valida el token descifrado con el contrato compartido: debe describir exactamente este generador. */
    @Test
    void generatedTokensSatisfyTheSharedConsumerFormat() {
        assertEquals(InvitationTokenGenerator.TOKEN_BYTES, com.sanigest.contract.company.event.InvitationTokenFormat.TOKEN_BYTES);
        assertEquals(InvitationTokenGenerator.TOKEN_LENGTH, com.sanigest.contract.company.event.InvitationTokenFormat.TOKEN_LENGTH);
        var generator = new InvitationTokenGenerator();
        for (int i = 0; i < 1000; i++) {
            assertTrue(com.sanigest.contract.company.event.InvitationTokenFormat.isWellFormed(generator.generate().rawToken()));
        }
    }

    @Test
    void successiveTokensDiffer() {
        var tokens = new HashSet<String>();
        var hashes = new HashSet<String>();
        for (int i = 0; i < 1_000; i++) {
            var token = generator.generate();
            tokens.add(token.rawToken());
            hashes.add(token.tokenHash());
        }
        assertEquals(1_000, tokens.size());
        assertEquals(1_000, hashes.size());
    }

    @Test
    void hashIsDeterministicAndDistinguishesTokens() {
        var a = generator.generate();
        var b = generator.generate();

        assertEquals(generator.hash(a.rawToken()), generator.hash(a.rawToken()));
        assertEquals(a.tokenHash(), generator.hash(a.rawToken()));
        assertNotEquals(generator.hash(a.rawToken()), generator.hash(b.rawToken()));
    }

    @Test
    void matchesOnlyTheOriginalToken() {
        var a = generator.generate();
        var b = generator.generate();

        assertTrue(generator.matches(a.rawToken(), a.tokenHash()));
        assertFalse(generator.matches(b.rawToken(), a.tokenHash()));
        assertFalse(generator.matches(a.tokenHash(), a.tokenHash()), "El hash no sirve como token");
        // Un carácter distinto.
        char last = a.rawToken().charAt(42);
        String altered = a.rawToken().substring(0, 42) + (last == 'A' ? 'B' : 'A');
        assertFalse(generator.matches(altered, a.tokenHash()));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "corto", "con+caracteres/no-url-safe+aaaaaaaaaaaaaaaaaaa",
        "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    void rejectsMalformedTokens(String raw) {
        var e = assertThrows(ServiceException.class, () -> generator.hash(raw));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertEquals("El token de invitación es inválido", e.getMessage());

        var valid = generator.generate();
        assertFalse(generator.matches(raw, valid.tokenHash()));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"abc", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"})
    void rejectsMalformedExpectedHash(String hash) {
        var token = generator.generate();
        var e = assertThrows(IllegalArgumentException.class, () -> generator.matches(token.rawToken(), hash));
        assertFalse(e.getMessage().contains(token.rawToken()));
    }

    @Test
    void errorMessagesNeverContainTheToken() {
        String almostValid = generator.generate().rawToken() + "x";
        var e = assertThrows(ServiceException.class, () -> generator.hash(almostValid));
        assertFalse(e.getMessage().contains(almostValid));
    }

    @Test
    void toStringRedactsSecretAndHash() {
        var token = generator.generate();
        var text = token.toString();

        assertFalse(text.contains(token.rawToken()));
        assertFalse(text.contains(token.tokenHash()));
        assertTrue(text.contains("redacted"));
    }

    @Test
    void jsonSerializationDoesNotExposeSecret() {
        var token = generator.generate();
        String output;
        try {
            output = JsonMapper.builder().build().writeValueAsString(token);
        } catch (JacksonException e) {
            output = String.valueOf(e.getMessage());
        }
        assertFalse(output.contains(token.rawToken()));
    }

    @Test
    void javaSerializationIsNotSupported() {
        var token = generator.generate();
        assertThrows(NotSerializableException.class,
            () -> new ObjectOutputStream(new ByteArrayOutputStream()).writeObject(token));
    }
}
