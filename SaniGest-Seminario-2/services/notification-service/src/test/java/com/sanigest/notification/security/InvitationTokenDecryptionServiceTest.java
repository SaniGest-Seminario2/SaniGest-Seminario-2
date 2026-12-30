package com.sanigest.notification.security;

import static com.sanigest.notification.support.InvitationEventFixtures.base64;
import static com.sanigest.notification.support.InvitationEventFixtures.testKey;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.notification.config.InvitationDecryptionProperties;
import com.sanigest.notification.support.InvitationEventFixtures;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.function.UnaryOperator;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;

/**
 * §30 (AES-GCM) and §31 (tampering with the AAD). The material is produced with the shared encryption Company
 * Service uses; the known vector, in addition, was generated only with {@code javax.crypto} outside that
 * implementation. TEST ONLY keys and tokens. These tests are not a cryptographic audit.
 */
class InvitationTokenDecryptionServiceTest {

    static final String KEY_ID = "invitation-key-v1";
    static final SecretKey KEY = testKey(0);
    static final SecureRandom RANDOM = new SecureRandom();

    static final InvitationEncryptionContext CONTEXT = new InvitationEncryptionContext(
        UUID.fromString("6f1c2d3e-4b5a-4c7d-8e9f-0a1b2c3d4e5f"), UUID.fromString("7a8b9c0d-1e2f-4a3b-8c4d-5e6f7a8b9c0d"),
        10L, "destino@example.com", "company.invitation.created", 1, "CASHIER", Instant.parse("2026-12-15T20:00:00.123456789Z"));

    SimpleMeterRegistry registry;
    InvitationTokenDecryptionService service;
    String token;
    EncryptedInvitationToken encrypted;

    @BeforeEach
    void setUp() {
        registry = new SimpleMeterRegistry();
        var keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, KEY_ID, base64(KEY), ""));
        service = new InvitationTokenDecryptionService(keys, new InvitationDecryptionMetrics(registry));
        token = InvitationEventFixtures.newToken();
        encrypted = InvitationTokenCipher.encrypt(KEY_ID, KEY, token, CONTEXT, RANDOM);
    }

    // ---------- §30 ----------

    @Test
    void tc01Tc02DecryptsExactlyTheOriginalToken() {
        try (var t = service.decrypt(encrypted, CONTEXT)) {
            assertEquals(token, read(t));
            assertEquals(43, t.length());
        }
        assertEquals(1.0, registry.counter("sanigest.notification.decryption.success").count());
        assertEquals(1, registry.find("sanigest.notification.decryption.duration").tag("result", "SUCCESS").timer().count());
    }

    @Test
    void knownAnswerVectorFromIndependentJdkCodeDecrypts() {
        // Same vector as InvitationTokenDecryptionContractTest (company-event-contract).
        var keys = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, "kat-key",
            "QEFCQ0RFRkdISUpLTE1OT1BRUlNUVVZXWFlaW1xdXl8=", ""));
        var kat = new InvitationTokenDecryptionService(keys, new InvitationDecryptionMetrics(registry));
        var context = new InvitationEncryptionContext(UUID.fromString("00000000-0000-0000-0000-000000000001"),
            UUID.fromString("00000000-0000-0000-0000-000000000002"), 10L, "usuario@example.com",
            "company.invitation.created", 1, "CASHIER", Instant.parse("2026-12-15T20:00:00Z"));
        var material = new EncryptedInvitationToken("AES-256-GCM", "kat-key", "oKGio6Slpqeoqaqr",
            "prZfR9G59x8vDXmy5Ix+ldhfhvOmGLR9mOq6/NyFH9UP8i0IqWJrxdAf30ds6nTQORN25oyIfcS1vFM=");
        try (var t = kat.decrypt(material, context)) {
            assertEquals("q9Yx3Rk2Vb8Lm0Nc7Hs4Jw1Pz6Tf5Ga-Ue_Ki2Od8Ew", read(t));
        }
    }

    @Test
    void tc03RejectsAWrongKeyForTheSameKeyId() {
        var wrong = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, KEY_ID, base64(testKey(1)), ""));
        var s = new InvitationTokenDecryptionService(wrong, new InvitationDecryptionMetrics(registry));
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> s.decrypt(encrypted, CONTEXT));
    }

    @Test
    void tc04RejectsAWrongNonce() {
        byte[] nonce = Base64.getDecoder().decode(encrypted.nonce());
        nonce[0] ^= 1;
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG,
            () -> service.decrypt(withNonce(Base64.getEncoder().encodeToString(nonce)), CONTEXT));
    }

    @Test
    void tc05Tc06Tc07Tc16TamperedTruncatedOrTagModifiedCiphertextYieldsNothing() {
        byte[] ct = Base64.getDecoder().decode(encrypted.ciphertext());
        for (int i = 0; i < ct.length; i++) {
            byte[] tampered = ct.clone();
            tampered[i] ^= 0x01;
            // Each byte of the body and each byte of the tag (the last 16).
            assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG,
                () -> service.decrypt(withCiphertext(b64(tampered)), CONTEXT));
        }
        byte[] truncated = java.util.Arrays.copyOf(ct, ct.length - 1);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> service.decrypt(withCiphertext(b64(truncated)), CONTEXT));
        byte[] onlyTag = java.util.Arrays.copyOfRange(ct, ct.length - 16, ct.length);
        assertFailure(DecryptionFailure.INVALID_CIPHERTEXT, () -> service.decrypt(withCiphertext(b64(onlyTag)), CONTEXT));
        byte[] extended = java.util.Arrays.copyOf(ct, ct.length + 1);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> service.decrypt(withCiphertext(b64(extended)), CONTEXT));
        assertEquals(0.0, registry.counter("sanigest.notification.decryption.success").count(), "ningún resultado");
    }

    @Test
    void tc09RejectsUnsupportedAlgorithmsBeforeResolvingAnyKey() {
        for (String algorithm : new String[] {"AES-128-GCM", "AES/ECB/PKCS5Padding", "aes-256-gcm", "AES-256-CBC", "none", ""}) {
            var material = new EncryptedInvitationToken(algorithm, "clave-que-no-existe", encrypted.nonce(), encrypted.ciphertext());
            assertFailure(DecryptionFailure.UNSUPPORTED_ENCRYPTION_ALGORITHM, () -> service.decrypt(material, CONTEXT));
        }
    }

    @Test
    void tc10Tc11Tc12StructuralFailuresAreClassifiedBeforeKeyResolution() {
        assertFailure(DecryptionFailure.INVALID_CIPHERTEXT, () -> service.decrypt(withCiphertext(""), CONTEXT));
        assertFailure(DecryptionFailure.INVALID_CIPHERTEXT, () -> service.decrypt(withCiphertext("%%%%"), CONTEXT));
        assertFailure(DecryptionFailure.INVALID_NONCE, () -> service.decrypt(withNonce("%%%%"), CONTEXT));
        assertFailure(DecryptionFailure.INVALID_NONCE, () -> service.decrypt(withNonce(""), CONTEXT));
        assertFailure(DecryptionFailure.INVALID_NONCE, () -> service.decrypt(withNonce(b64(new byte[16])), CONTEXT));
        assertFailure(DecryptionFailure.INVALID_NONCE, () -> service.decrypt(withNonce(b64(new byte[11])), CONTEXT));
        // Broken material with an unknown keyId: the material is reported, not the key (it is not retryable).
        var broken = new EncryptedInvitationToken("AES-256-GCM", "desconocida", "%%%%", encrypted.ciphertext());
        assertFailure(DecryptionFailure.INVALID_NONCE, () -> service.decrypt(broken, CONTEXT));
    }

    @Test
    void tc13UnknownKeyIdFails() {
        var other = InvitationTokenCipher.encrypt("invitation-key-v9", KEY, token, CONTEXT, RANDOM);
        var e = assertFailure(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, () -> service.decrypt(other, CONTEXT));
        assertTrue(e.retryable());
        assertFailure(DecryptionFailure.INVALID_KEY_ID,
            () -> service.decrypt(new EncryptedInvitationToken("AES-256-GCM", "../k", encrypted.nonce(), encrypted.ciphertext()), CONTEXT));
    }

    @Test
    void tc14DecryptedTextMustHaveTheGeneratorFormat() {
        for (String plain : new String[] {"fixture-token-" + UUID.randomUUID(), token.substring(1), token + "A",
            token.substring(0, 42) + "x" /* non-canonical leftover bits */, token.substring(0, 42) + "+", " " + token.substring(1), token.substring(0, 42) + "="}) {
            var material = InvitationTokenCipher.encrypt(KEY_ID, KEY, plain, CONTEXT, RANDOM);
            assertFailure(DecryptionFailure.INVALID_DECRYPTED_TOKEN, () -> service.decrypt(material, CONTEXT));
        }
    }

    @Test
    void keysOfAnotherAlgorithmOrSizeAreRejected() {
        DecryptionKeyProvider hmac = keyId -> new SecretKeySpec(new byte[32], "HmacSHA256");
        DecryptionKeyProvider aes128 = keyId -> new SecretKeySpec(new byte[16], "AES");
        for (var keys : new DecryptionKeyProvider[] {hmac, aes128}) {
            var s = new InvitationTokenDecryptionService(keys, new InvitationDecryptionMetrics(registry));
            assertFailure(DecryptionFailure.INVALID_DECRYPTION_KEY, () -> s.decrypt(encrypted, CONTEXT));
        }
    }

    @Test
    void contextMustBeTheInvitationContractAndBothArgumentsAreRequired() {
        var otherType = new InvitationEncryptionContext(CONTEXT.eventId(), CONTEXT.invitationId(), CONTEXT.companyId(),
            CONTEXT.recipientEmail(), "company.invitation.revoked", 1, CONTEXT.role(), CONTEXT.expiresAt());
        assertFailure(DecryptionFailure.INVALID_ENCRYPTION_CONTEXT, () -> service.decrypt(encrypted, otherType));
        assertFailure(DecryptionFailure.INVALID_ENCRYPTION_CONTEXT, () -> service.decrypt(encrypted, null));
        assertFailure(DecryptionFailure.INVALID_PROTECTED_TOKEN, () -> service.decrypt(null, CONTEXT));
    }

    @Test
    void tc15ConcurrentDecryptionsAreIndependent() throws Exception {
        var executor = Executors.newFixedThreadPool(8);
        try {
            var tasks = new ArrayList<Callable<Boolean>>();
            for (int i = 0; i < 200; i++) {
                final boolean tamper = i % 5 == 0;
                tasks.add(() -> {
                    String t = InvitationEventFixtures.newToken();
                    var context = new InvitationEncryptionContext(UUID.randomUUID(), UUID.randomUUID(), 3L,
                        "x@example.com", "company.invitation.created", 1, "VIEWER", Instant.parse("2027-01-01T00:00:00Z"));
                    var m = InvitationTokenCipher.encrypt(KEY_ID, KEY, t, context, RANDOM);
                    if (tamper) {
                        byte[] ct = Base64.getDecoder().decode(m.ciphertext());
                        ct[3] ^= 1;
                        var bad = new EncryptedInvitationToken(m.algorithm(), m.keyId(), m.nonce(), b64(ct));
                        try {
                            service.decrypt(bad, context);
                            return false;
                        } catch (InvitationDecryptionException e) {
                            return e.failure() == DecryptionFailure.INVALID_AUTHENTICATION_TAG;
                        }
                    }
                    try (var d = service.decrypt(m, context)) {
                        return t.equals(read(d));
                    }
                });
            }
            for (var f : executor.invokeAll(tasks)) {
                assertTrue(f.get());
            }
        } finally {
            executor.shutdownNow();
        }
    }

    // ---------- §31: any change in an authenticated field invalidates the tag ----------

    @Test
    void anyChangeInAnAuthenticatedFieldFailsAuthentication() {
        var c = CONTEXT;
        java.util.Map<String, InvitationEncryptionContext> altered = new java.util.LinkedHashMap<>();
        altered.put("eventId", ctx(c, b -> new InvitationEncryptionContext(UUID.randomUUID(), b.invitationId(), b.companyId(), b.recipientEmail(), b.eventType(), b.eventVersion(), b.role(), b.expiresAt())));
        altered.put("invitationId", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), UUID.randomUUID(), b.companyId(), b.recipientEmail(), b.eventType(), b.eventVersion(), b.role(), b.expiresAt())));
        altered.put("companyId 10→20", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), b.invitationId(), 20L, b.recipientEmail(), b.eventType(), b.eventVersion(), b.role(), b.expiresAt())));
        altered.put("recipientEmail", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), b.invitationId(), b.companyId(), "otro@example.com", b.eventType(), b.eventVersion(), b.role(), b.expiresAt())));
        altered.put("recipientEmail mayúsculas", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), b.invitationId(), b.companyId(), "Destino@example.com", b.eventType(), b.eventVersion(), b.role(), b.expiresAt())));
        altered.put("role", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), b.invitationId(), b.companyId(), b.recipientEmail(), b.eventType(), b.eventVersion(), "ADMIN", b.expiresAt())));
        altered.put("expiresAt +1ns", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), b.invitationId(), b.companyId(), b.recipientEmail(), b.eventType(), b.eventVersion(), b.role(), b.expiresAt().plusNanos(1))));
        altered.put("expiresAt truncado a µs", ctx(c, b -> new InvitationEncryptionContext(b.eventId(), b.invitationId(), b.companyId(), b.recipientEmail(), b.eventType(), b.eventVersion(), b.role(), b.expiresAt().truncatedTo(java.time.temporal.ChronoUnit.MICROS))));
        for (var entry : altered.entrySet()) {
            assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> service.decrypt(encrypted, entry.getValue()), entry.getKey());
        }
        // Different eventType and eventVersion are rejected earlier, as a context foreign to the contract.
        var v2 = new InvitationEncryptionContext(c.eventId(), c.invitationId(), c.companyId(), c.recipientEmail(), c.eventType(), 2, c.role(), c.expiresAt());
        assertFailure(DecryptionFailure.INVALID_ENCRYPTION_CONTEXT, () -> service.decrypt(encrypted, v2));
    }

    @Test
    void ciphertextCannotBeReusedForAnotherInvitationRecipientOrCompany() {
        String tokenB = InvitationEventFixtures.newToken();
        var contextB = new InvitationEncryptionContext(UUID.randomUUID(), UUID.randomUUID(), 20L, "otra@example.com",
            "company.invitation.created", 1, "VIEWER", CONTEXT.expiresAt());
        var encryptedB = InvitationTokenCipher.encrypt(KEY_ID, KEY, tokenB, contextB, RANDOM);

        // A's material with B's metadata and vice versa.
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> service.decrypt(encrypted, contextB));
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> service.decrypt(encryptedB, CONTEXT));
        // A's nonce with B's ciphertext.
        var mixed = new EncryptedInvitationToken("AES-256-GCM", KEY_ID, encrypted.nonce(), encryptedB.ciphertext());
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG, () -> service.decrypt(mixed, contextB));
    }

    // ---------- helpers ----------

    private InvitationDecryptionException assertFailure(DecryptionFailure expected, org.junit.jupiter.api.function.Executable call) {
        return assertFailure(expected, call, expected.name());
    }

    private InvitationDecryptionException assertFailure(DecryptionFailure expected, org.junit.jupiter.api.function.Executable call,
                                                        String message) {
        double before = failures(expected);
        var e = assertThrows(InvitationDecryptionException.class, call, message);
        assertEquals(expected, e.failure(), message);
        assertFalse(e.getMessage().contains(token), "el mensaje no contiene el token");
        assertFalse(e.getMessage().contains(encrypted.ciphertext()));
        assertNull(e.getCause());
        assertEquals(before + 1, failures(expected), "métrica de fallo por motivo");
        return e;
    }

    private double failures(DecryptionFailure reason) {
        var c = registry.find("sanigest.notification.decryption.failure").tag("reason", reason.name()).counter();
        return c == null ? 0 : c.count();
    }

    static String read(DecryptedInvitationToken t) {
        return t.withToken(chars -> new StringBuilder().append(chars).toString());
    }

    private static InvitationEncryptionContext ctx(InvitationEncryptionContext base, UnaryOperator<InvitationEncryptionContext> change) {
        return change.apply(base);
    }

    private EncryptedInvitationToken withNonce(String nonce) {
        return new EncryptedInvitationToken(encrypted.algorithm(), encrypted.keyId(), nonce, encrypted.ciphertext());
    }

    private EncryptedInvitationToken withCiphertext(String ciphertext) {
        return new EncryptedInvitationToken(encrypted.algorithm(), encrypted.keyId(), encrypted.nonce(), ciphertext);
    }

    private static String b64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }
}
