package com.sanigest.notification.support;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Consumer;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * {@code company.invitation.created} v1 events as Company Service publishes them: same contract, same
 * serializer (default Jackson 3, like {@code OutboxPayloadSerializer}) and a token truly encrypted with a TEST
 * ONLY key (bytes 0..31). The token has the real format of Company Service's generator (32 random bytes in
 * URL-safe Base64 without padding), but it is a test value, not a real secret.
 */
public final class InvitationEventFixtures {

    public static final String TEST_KEY_ID = "test-key-v1";
    public static final SecretKey TEST_KEY = new SecretKeySpec(bytes(), "AES");
    /** {@link #TEST_KEY} in Base64, to configure decryption in tests. */
    public static final String TEST_KEY_BASE64 = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final JsonMapper JSON = JsonMapper.builder().build();

    public record Fixture(String json, UUID eventId, UUID invitationId, String rawToken, CompanyInvitationCreatedEvent event) {}

    private InvitationEventFixtures() {}

    public static Fixture valid(Instant occurredAt) {
        return valid(UUID.randomUUID(), UUID.randomUUID(), "ana@example.com", occurredAt, Duration.ofHours(48));
    }

    public static Fixture valid(UUID eventId, UUID invitationId, String email, Instant occurredAt, Duration ttl) {
        return valid(eventId, invitationId, 42L, email, "CASHIER", occurredAt, occurredAt.plus(ttl), TEST_KEY_ID, TEST_KEY);
    }

    /** Full event with a chosen key, company, role and expiration (rotation, swapping, dates). */
    public static Fixture valid(UUID eventId, UUID invitationId, long companyId, String email, String role,
                                Instant occurredAt, Instant expiresAt, String keyId, SecretKey key) {
        var data = new CompanyInvitationCreatedEvent.Data(invitationId, companyId, "Comercial del Caribe", email, role,
            UUID.fromString("11111111-2222-3333-4444-555555555555"), expiresAt);
        String rawToken = newToken();
        var token = InvitationTokenCipher.encrypt(keyId, key, rawToken,
            InvitationEncryptionContext.forCreatedEvent(eventId, data), RANDOM);
        var event = CompanyInvitationCreatedEvent.of(eventId, occurredAt, data, token);
        return new Fixture(JSON.writeValueAsString(event), eventId, invitationId, rawToken, event);
    }

    /** Like {@code InvitationTokenGenerator}: 32 bytes of SecureRandom in URL-safe Base64 without padding (43 characters). */
    public static String newToken() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    /** Hexadecimal SHA-256, like the {@code tokenHash} Company Service persists. */
    public static String sha256Hex(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception exception) {
            throw new IllegalStateException(exception);
        }
    }

    /** TEST ONLY AES key with bytes {@code start..start+31}. */
    public static SecretKey testKey(int start) {
        byte[] randomBytes = new byte[32];
        for (int i = 0; i < randomBytes.length; i++) randomBytes[i] = (byte) (start + i);
        return new SecretKeySpec(randomBytes, "AES");
    }

    public static String base64(SecretKey key) {
        return Base64.getEncoder().encodeToString(key.getEncoded());
    }

    /** Copy of the JSON with a modification on the tree. */
    public static String mutate(String json, Consumer<ObjectNode> change) {
        ObjectNode root = (ObjectNode) JSON.readTree(json);
        change.accept(root);
        return JSON.writeValueAsString(root);
    }

    public static ObjectNode data(ObjectNode root) {
        return (ObjectNode) root.get("data");
    }

    public static ObjectNode token(ObjectNode root) {
        return (ObjectNode) root.get("protectedToken");
    }

    private static byte[] bytes() {
        byte[] key = new byte[InvitationTokenCipher.KEY_BYTES];
        for (int i = 0; i < key.length; i++) key[i] = (byte) i;
        return key;
    }
}
