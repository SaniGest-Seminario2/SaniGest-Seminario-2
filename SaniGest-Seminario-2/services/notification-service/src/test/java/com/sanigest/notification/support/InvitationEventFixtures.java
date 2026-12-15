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
 * Eventos {@code company.invitation.created} v1 como los publica Company Service: mismo contrato, mismo
 * serializador (Jackson 3 por defecto, como {@code OutboxPayloadSerializer}) y token cifrado de verdad con una
 * clave SOLO DE PRUEBA (bytes 0..31). El token tiene el formato real del generador de Company Service (32 bytes
 * aleatorios en Base64 URL-safe sin relleno), pero es un valor de prueba, no un secreto real.
 */
public final class InvitationEventFixtures {

    public static final String TEST_KEY_ID = "test-key-v1";
    public static final SecretKey TEST_KEY = new SecretKeySpec(bytes(), "AES");
    /** {@link #TEST_KEY} en Base64, para configurar el descifrado en pruebas. */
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

    /** Evento completo con clave, empresa, rol y expiración elegidos (rotación, intercambio, fechas). */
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

    /** Como {@code InvitationTokenGenerator}: 32 bytes de SecureRandom en Base64 URL-safe sin relleno (43 caracteres). */
    public static String newToken() {
        byte[] raw = new byte[32];
        RANDOM.nextBytes(raw);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }

    /** SHA-256 hexadecimal, como el {@code tokenHash} que persiste Company Service. */
    public static String sha256Hex(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.US_ASCII)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** Clave AES SOLO DE PRUEBA con bytes {@code start..start+31}. */
    public static SecretKey testKey(int start) {
        byte[] b = new byte[32];
        for (int i = 0; i < b.length; i++) b[i] = (byte) (start + i);
        return new SecretKeySpec(b, "AES");
    }

    public static String base64(SecretKey key) {
        return Base64.getEncoder().encodeToString(key.getEncoded());
    }

    /** Copia del JSON con una modificación sobre el árbol. */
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
