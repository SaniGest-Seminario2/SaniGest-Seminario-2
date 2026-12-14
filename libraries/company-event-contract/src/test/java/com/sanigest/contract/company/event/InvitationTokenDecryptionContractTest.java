package com.sanigest.contract.company.event;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.event.InvitationTokenCryptoException.Reason;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

/**
 * Contrato de descifrado que comparten Company Service (productor) y Notification Service (consumidor).
 * <p>
 * El vector conocido se generó <b>fuera</b> de {@link InvitationTokenCipher}, solo con {@code javax.crypto} y una
 * codificación del AAD escrita de forma independiente con {@code DataOutputStream}: si el formato cambiara
 * (orden de campos, codificación, Base64, tag), esta prueba fallaría aunque cifrar y descifrar con la misma
 * implementación siguiera funcionando. Todo el material es SOLO DE PRUEBA. No es una auditoría criptográfica.
 */
class InvitationTokenDecryptionContractTest {

    /** Bytes 0x40..0x5F. */
    static final String KAT_KEY = "QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8=";
    /** Bytes 0xA0..0xAB. */
    static final String KAT_NONCE = "oKGio6Slpqeoqaqr";
    static final String KAT_TOKEN = "q9Yx3Rk2Vb8Lm0Nc7Hs4Jw1Pz6Tf5Ga-Ue_Ki2Od8Ew";
    static final String KAT_CIPHERTEXT =
        "prZfR9G59x8vDXmy5Ix+ldhfhvOmGLR9mOq6/NyFH9UP8i0IqWJrxdAf30ds6nTQORN25oyIfcS1vFM=";

    static final InvitationEncryptionContext KAT_CONTEXT = new InvitationEncryptionContext(
        UUID.fromString("00000000-0000-0000-0000-000000000001"),
        UUID.fromString("00000000-0000-0000-0000-000000000002"),
        10L, "usuario@example.com", "company.invitation.created", 1, "CASHIER",
        Instant.parse("2026-12-15T20:00:00Z"));

    static final SecretKey KEY = new SecretKeySpec(Base64.getDecoder().decode(KAT_KEY), "AES");
    static final EncryptedInvitationToken KAT = new EncryptedInvitationToken("AES-256-GCM", "kat-key", KAT_NONCE, KAT_CIPHERTEXT);

    @Test
    void knownAnswerVectorDecryptsToTheExpectedToken() {
        byte[] plain = InvitationTokenCipher.decryptToBytes(KEY, KAT, KAT_CONTEXT);
        assertArrayEquals(KAT_TOKEN.getBytes(StandardCharsets.US_ASCII), plain);
        assertEquals(KAT_TOKEN, InvitationTokenCipher.decrypt(KEY, KAT, KAT_CONTEXT));
    }

    @Test
    void producerEncryptionWithTheSameNonceReproducesTheKnownVector() {
        var produced = InvitationTokenCipher.encrypt("kat-key", KEY, KAT_TOKEN, KAT_CONTEXT, Base64.getDecoder().decode(KAT_NONCE));
        assertEquals(KAT, produced);
    }

    @Test
    void failuresAreClassifiedWithoutLeakingMaterial() {
        assertReason(Reason.UNSUPPORTED_ALGORITHM, KEY, with("AES-128-GCM", KAT_NONCE, KAT_CIPHERTEXT), KAT_CONTEXT);
        assertReason(Reason.UNSUPPORTED_ALGORITHM, KEY, with("aes-256-gcm", KAT_NONCE, KAT_CIPHERTEXT), KAT_CONTEXT);
        assertReason(Reason.INVALID_NONCE, KEY, with("AES-256-GCM", "", KAT_CIPHERTEXT), KAT_CONTEXT);
        assertReason(Reason.INVALID_NONCE, KEY, with("AES-256-GCM", "%%%", KAT_CIPHERTEXT), KAT_CONTEXT);
        assertReason(Reason.INVALID_NONCE, KEY, with("AES-256-GCM", b64(new byte[16]), KAT_CIPHERTEXT), KAT_CONTEXT);
        assertReason(Reason.INVALID_NONCE, KEY, with("AES-256-GCM", b64(new byte[8]), KAT_CIPHERTEXT), KAT_CONTEXT);
        assertReason(Reason.INVALID_CIPHERTEXT, KEY, with("AES-256-GCM", KAT_NONCE, ""), KAT_CONTEXT);
        assertReason(Reason.INVALID_CIPHERTEXT, KEY, with("AES-256-GCM", KAT_NONCE, "no es base64!"), KAT_CONTEXT);
        assertReason(Reason.INVALID_CIPHERTEXT, KEY, with("AES-256-GCM", KAT_NONCE, b64(new byte[16])), KAT_CONTEXT);
        assertReason(Reason.INVALID_CIPHERTEXT, KEY, with("AES-256-GCM", KAT_NONCE, b64(new byte[16 + 1025])), KAT_CONTEXT);
        assertReason(Reason.INVALID_KEY, new SecretKeySpec(new byte[16], "AES"), KAT, KAT_CONTEXT);
        assertReason(Reason.INVALID_KEY, new SecretKeySpec(new byte[32], "HmacSHA256"), KAT, KAT_CONTEXT);
        assertReason(Reason.INVALID_KEY, null, KAT, KAT_CONTEXT);
    }

    @Test
    void tamperingIsDetectedByTheAuthenticationTag() {
        byte[] ct = Base64.getDecoder().decode(KAT_CIPHERTEXT);
        byte[] body = ct.clone();
        body[0] ^= 0x01;
        byte[] tag = ct.clone();
        tag[ct.length - 1] ^= (byte) 0x80;
        byte[] truncated = java.util.Arrays.copyOf(ct, ct.length - 1);
        byte[] nonce = Base64.getDecoder().decode(KAT_NONCE);
        nonce[11] ^= 0x01;

        assertReason(Reason.AUTHENTICATION_FAILED, KEY, with("AES-256-GCM", KAT_NONCE, b64(body)), KAT_CONTEXT);
        assertReason(Reason.AUTHENTICATION_FAILED, KEY, with("AES-256-GCM", KAT_NONCE, b64(tag)), KAT_CONTEXT);
        assertReason(Reason.AUTHENTICATION_FAILED, KEY, with("AES-256-GCM", KAT_NONCE, b64(truncated)), KAT_CONTEXT);
        assertReason(Reason.AUTHENTICATION_FAILED, KEY, with("AES-256-GCM", b64(nonce), KAT_CIPHERTEXT), KAT_CONTEXT);
        byte[] other = new byte[32];
        assertReason(Reason.AUTHENTICATION_FAILED, new SecretKeySpec(other, "AES"), KAT, KAT_CONTEXT);
    }

    @Test
    void nonCanonicalBase64IsRejectedEvenIfTheJdkWouldDecodeIt() {
        // Sin relleno: el decodificador del JDK lo acepta, pero no es lo que emite el productor.
        String unpadded = KAT_CIPHERTEXT.replace("=", "");
        assertReason(Reason.INVALID_CIPHERTEXT, KEY, with("AES-256-GCM", KAT_NONCE, unpadded), KAT_CONTEXT);
        // URL-safe en lugar de estándar.
        String urlSafe = KAT_CIPHERTEXT.replace('+', '-').replace('/', '_');
        assertReason(Reason.INVALID_CIPHERTEXT, KEY, with("AES-256-GCM", KAT_NONCE, urlSafe), KAT_CONTEXT);
        // Con espacios.
        assertReason(Reason.INVALID_NONCE, KEY, with("AES-256-GCM", " " + KAT_NONCE, KAT_CIPHERTEXT), KAT_CONTEXT);
    }

    @Test
    void concurrentDecryptionsDoNotShareCipherState() throws Exception {
        var random = new SecureRandom();
        var executor = Executors.newFixedThreadPool(8);
        try {
            var tasks = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 200; i++) {
                tasks.add(() -> {
                    byte[] raw = new byte[32];
                    random.nextBytes(raw);
                    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
                    var context = new InvitationEncryptionContext(UUID.randomUUID(), UUID.randomUUID(), 7L,
                        "c@example.com", "company.invitation.created", 1, "VIEWER", Instant.parse("2027-01-01T00:00:00Z"));
                    var encrypted = InvitationTokenCipher.encrypt("k", KEY, token, context, random);
                    return token.equals(InvitationTokenCipher.decrypt(KEY, encrypted, context))
                        && KAT_TOKEN.equals(InvitationTokenCipher.decrypt(KEY, KAT, KAT_CONTEXT));
                });
            }
            for (Future<Boolean> f : executor.invokeAll(tasks)) {
                assertTrue(f.get());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void tokenFormatMatchesTheGeneratorContract() {
        assertTrue(InvitationTokenFormat.isWellFormed(KAT_TOKEN));
        assertTrue(InvitationTokenFormat.isWellFormed(KAT_TOKEN.getBytes(StandardCharsets.US_ASCII)));
        var random = new SecureRandom();
        for (int i = 0; i < 500; i++) {
            byte[] raw = new byte[32];
            random.nextBytes(raw);
            assertTrue(InvitationTokenFormat.isWellFormed(Base64.getUrlEncoder().withoutPadding().encodeToString(raw)));
        }
        // Último carácter con bits sobrantes distintos de cero: el JDK lo decodifica, pero no es canónico.
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN.substring(0, 42) + "x"));
        assertFalse(InvitationTokenFormat.isWellFormed((String) null));
        assertFalse(InvitationTokenFormat.isWellFormed(""));
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN.substring(1)));
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN + "A"));
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN + "="));
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN.substring(0, 42) + "+"));
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN.substring(0, 42) + " "));
        assertFalse(InvitationTokenFormat.isWellFormed(KAT_TOKEN.substring(0, 42) + "é"));
        assertFalse(InvitationTokenFormat.isWellFormed("fixture-token-" + UUID.randomUUID()));
    }

    private static void assertReason(Reason expected, SecretKey key, EncryptedInvitationToken token,
                                     InvitationEncryptionContext context) {
        var e = assertThrows(InvitationTokenCryptoException.class, () -> InvitationTokenCipher.decryptToBytes(key, token, context));
        assertEquals(expected, e.reason());
        assertFalse(e.getMessage().contains(KAT_TOKEN));
        assertFalse(e.getMessage().contains(token.ciphertext().isEmpty() ? "\u0000" : token.ciphertext()));
        assertNull(e.getCause(), "sin causa que pueda acabar en un log");
    }

    private static EncryptedInvitationToken with(String algorithm, String nonce, String ciphertext) {
        return new EncryptedInvitationToken(algorithm, "kat-key", nonce, ciphertext);
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
