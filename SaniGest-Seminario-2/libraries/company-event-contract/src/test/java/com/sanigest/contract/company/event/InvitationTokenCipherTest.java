package com.sanigest.contract.company.event;

import static org.junit.jupiter.api.Assertions.*;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

/**
 * Pruebas funcionales del formato. No demuestran por sí solas la seguridad: esta se apoya en AES-GCM del JDK,
 * en nonces aleatorios únicos y en la gestión de claves.
 */
class InvitationTokenCipherTest {

    /** Claves SOLO DE PRUEBA: patrones evidentes, nunca usar fuera de los tests. */
    private static final SecretKey TEST_KEY = key(0);
    private static final SecretKey OTHER_TEST_KEY = key(100);
    private static final String TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCd";

    private static final InvitationEncryptionContext CONTEXT = new InvitationEncryptionContext(
        UUID.fromString("00000000-0000-0000-0000-000000000001"),
        UUID.fromString("00000000-0000-0000-0000-000000000002"),
        10L, "usuario@example.com", "company.invitation.created", 1, "CASHIER",
        Instant.parse("2026-12-15T20:00:00Z"));

    private final SecureRandom random = new SecureRandom();

    @Test
    void encryptsAndDecryptsWithTheSameKeyAndContext() {
        var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);

        assertEquals("AES-256-GCM", encrypted.algorithm());
        assertEquals("test-key", encrypted.keyId());
        assertEquals(12, Base64.getDecoder().decode(encrypted.nonce()).length);
        assertEquals(TOKEN.length() + 16, Base64.getDecoder().decode(encrypted.ciphertext()).length);
        assertFalse(encrypted.ciphertext().contains(TOKEN));
        assertEquals(TOKEN, InvitationTokenCipher.decrypt(TEST_KEY, encrypted, CONTEXT));
    }

    @Test
    void usesAFreshNonceForEveryEncryption() {
        var nonces = new HashSet<String>();
        var ciphertexts = new HashSet<String>();
        for (int i = 0; i < 200; i++) {
            var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);
            nonces.add(encrypted.nonce());
            ciphertexts.add(encrypted.ciphertext());
        }
        assertEquals(200, nonces.size());
        assertEquals(200, ciphertexts.size());
    }

    @Test
    void rejectsInvalidKeys() {
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.encrypt("k", new SecretKeySpec(new byte[16], "AES"), TOKEN, CONTEXT, random));
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.encrypt("k", new SecretKeySpec(new byte[31], "AES"), TOKEN, CONTEXT, random));
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.encrypt("k", new SecretKeySpec(new byte[32], "HmacSHA256"), TOKEN, CONTEXT, random));
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.encrypt("k", null, TOKEN, CONTEXT, random));
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.encrypt(" ", TEST_KEY, TOKEN, CONTEXT, random));
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.encrypt("k", TEST_KEY, "", CONTEXT, random));
    }

    @Test
    void rejectsTamperedCiphertextAndNonce() {
        var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);

        var tamperedCiphertext = new EncryptedInvitationToken(encrypted.algorithm(), encrypted.keyId(),
            encrypted.nonce(), flipFirstBit(encrypted.ciphertext()));
        var tamperedNonce = new EncryptedInvitationToken(encrypted.algorithm(), encrypted.keyId(),
            flipFirstBit(encrypted.nonce()), encrypted.ciphertext());
        var truncated = new EncryptedInvitationToken(encrypted.algorithm(), encrypted.keyId(), encrypted.nonce(),
            Base64.getEncoder().encodeToString(new byte[8]));
        var notBase64 = new EncryptedInvitationToken(encrypted.algorithm(), encrypted.keyId(), "%%%", encrypted.ciphertext());
        var otherAlgorithm = new EncryptedInvitationToken("AES-128-CBC", encrypted.keyId(), encrypted.nonce(), encrypted.ciphertext());

        for (var token : new EncryptedInvitationToken[] {tamperedCiphertext, tamperedNonce, truncated, notBase64, otherAlgorithm}) {
            var e = assertThrows(InvitationTokenCryptoException.class, () -> InvitationTokenCipher.decrypt(TEST_KEY, token, CONTEXT));
            assertFalse(e.getMessage().contains(TOKEN));
        }
    }

    @Test
    void rejectsADifferentKey() {
        var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);
        assertThrows(InvitationTokenCryptoException.class, () -> InvitationTokenCipher.decrypt(OTHER_TEST_KEY, encrypted, CONTEXT));
    }

    @Test
    void rejectsAnyChangeInAuthenticatedMetadata() {
        var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);
        var c = CONTEXT;
        var altered = new InvitationEncryptionContext[] {
            new InvitationEncryptionContext(UUID.randomUUID(), c.invitationId(), c.companyId(), c.recipientEmail(), c.eventType(), c.eventVersion(), c.role(), c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), UUID.randomUUID(), c.companyId(), c.recipientEmail(), c.eventType(), c.eventVersion(), c.role(), c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), c.invitationId(), 11L, c.recipientEmail(), c.eventType(), c.eventVersion(), c.role(), c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), c.invitationId(), c.companyId(), "otro@example.com", c.eventType(), c.eventVersion(), c.role(), c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), c.invitationId(), c.companyId(), c.recipientEmail(), "company.invitation.revoked", c.eventVersion(), c.role(), c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), c.invitationId(), c.companyId(), c.recipientEmail(), c.eventType(), 2, c.role(), c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), c.invitationId(), c.companyId(), c.recipientEmail(), c.eventType(), c.eventVersion(), "ADMIN", c.expiresAt()),
            new InvitationEncryptionContext(c.eventId(), c.invitationId(), c.companyId(), c.recipientEmail(), c.eventType(), c.eventVersion(), c.role(), c.expiresAt().plusSeconds(1)),
        };
        for (var context : altered) {
            assertThrows(InvitationTokenCryptoException.class, () -> InvitationTokenCipher.decrypt(TEST_KEY, encrypted, context), context::toString);
        }
    }

    @Test
    void aadEncodingIsLengthPrefixedAndUnambiguous() throws Exception {
        // Implementación independiente del formato documentado.
        var expected = new ByteArrayOutputStream();
        var out = new DataOutputStream(expected);
        for (String field : new String[] {"sanigest:company.invitation.token:aad:v1",
            "00000000-0000-0000-0000-000000000001", "00000000-0000-0000-0000-000000000002", "10",
            "usuario@example.com", "company.invitation.created", "1", "CASHIER", "2026-12-15T20:00:00Z"}) {
            byte[] bytes = field.getBytes(StandardCharsets.UTF_8);
            out.writeInt(bytes.length);
            out.write(bytes);
        }
        assertArrayEquals(expected.toByteArray(), CONTEXT.toAad());

        // Sin prefijo de longitud, ("ab","c") y ("a","bc") serían iguales; con él no.
        var a = new InvitationEncryptionContext(c().eventId(), c().invitationId(), 1L, "ab", "c", 1, "R", c().expiresAt());
        var b = new InvitationEncryptionContext(c().eventId(), c().invitationId(), 1L, "a", "bc", 1, "R", c().expiresAt());
        assertFalse(java.util.Arrays.equals(a.toAad(), b.toAad()));
    }

    @Test
    void documentedFormatCanBeDecryptedWithPlainJdkPrimitives() throws Exception {
        var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);

        // Lo que haría un consumidor siguiendo solo la documentación.
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, TEST_KEY, new GCMParameterSpec(128, Base64.getDecoder().decode(encrypted.nonce())));
        cipher.updateAAD(CONTEXT.toAad());
        byte[] plain = cipher.doFinal(Base64.getDecoder().decode(encrypted.ciphertext()));
        assertEquals(TOKEN, new String(plain, StandardCharsets.UTF_8));
    }

    @Test
    void fixedNonceVectorIsStable() {
        // Vector de regresión (solo pruebas): con clave y nonce fijos, el resultado es determinista.
        byte[] nonce = new byte[12];
        var first = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, nonce);
        var second = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, nonce.clone());
        assertEquals(first.ciphertext(), second.ciphertext());
        assertEquals("AAAAAAAAAAAAAAAA", first.nonce());
    }

    @Test
    void representationsDoNotExposeSecretsOrEmail() {
        var encrypted = InvitationTokenCipher.encrypt("test-key", TEST_KEY, TOKEN, CONTEXT, random);
        assertFalse(encrypted.toString().contains(encrypted.ciphertext()));
        assertFalse(encrypted.toString().contains(encrypted.nonce()));
        assertFalse(CONTEXT.toString().contains("usuario@example.com"));

        var data = new CompanyInvitationCreatedEvent.Data(CONTEXT.invitationId(), 10L, "Comercial del Caribe",
            "usuario@example.com", "CASHIER", UUID.randomUUID(), CONTEXT.expiresAt());
        var event = CompanyInvitationCreatedEvent.of(CONTEXT.eventId(), Instant.parse("2026-12-13T20:00:00Z"), data, encrypted);
        assertFalse(event.toString().contains("usuario@example.com"));
        assertFalse(event.toString().contains(encrypted.ciphertext()));
        assertEquals(CONTEXT.eventId().toString(), event.id());
        assertEquals(CONTEXT.invitationId().toString(), event.aggregateId());
        assertEquals("company.invitation.created.v1", CompanyInvitationCreatedEvent.LOGICAL_NAME);
        assertEquals(CONTEXT.toString(), InvitationEncryptionContext.of(event).toString());
        assertArrayEquals(CONTEXT.toAad(), InvitationEncryptionContext.of(event).toAad());
    }

    private static InvitationEncryptionContext c() {
        return CONTEXT;
    }

    private static SecretKey key(int start) {
        byte[] bytes = new byte[32];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) (start + i);
        }
        return new SecretKeySpec(bytes, "AES");
    }

    private static String flipFirstBit(String base64) {
        byte[] bytes = Base64.getDecoder().decode(base64);
        bytes[0] ^= 1;
        return Base64.getEncoder().encodeToString(bytes);
    }
}
