package com.sanigest.notification.integration;

import static com.sanigest.notification.support.InvitationEventFixtures.base64;
import static com.sanigest.notification.support.InvitationEventFixtures.testKey;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenFormat;
import com.sanigest.notification.config.InvitationDecryptionProperties;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;
import com.sanigest.notification.security.DecryptedInvitationToken;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.security.SecurityTestAccess;
import com.sanigest.notification.support.ConsumedInvitations;
import com.sanigest.notification.support.ConsumedInvitations.Consumed;
import com.sanigest.notification.support.InvitationEventFixtures;
import com.sanigest.notification.support.InvitationEventFixtures.Fixture;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * §34: Company Service cifra, Notification Service descifra.
 * <p>
 * Sin dependencia Maven hacia Company Service: el productor se reproduce con sus mismas piezas compartidas
 * ({@code InvitationTokenCipher.encrypt}, que es lo único que hace {@code InvitationTokenEncryptionService} además de
 * elegir la clave activa; {@code InvitationEncryptionContext.forCreatedEvent}; y el {@code JsonMapper} por defecto de
 * Jackson 3, igual que {@code OutboxPayloadSerializer}). Los tokens tienen el formato de {@code InvitationTokenGenerator}.
 * Del lado consumidor todo es código real: {@code EventValidator}, {@code CompanyInvitationEventHandler},
 * {@code NotificationSecretResolver} e {@code InvitationTokenDecryptionService}. Company Service tiene la prueba
 * simétrica ({@code InvitationTokenEncryptionServiceTest}) con su servicio real de cifrado.
 * TC-03 (PostgreSQL) está en {@link InvitationDecryptionKafkaIntegrationTest}.
 */
class InvitationCryptoInteroperabilityTest {

    static final Instant NOW = Instant.parse("2026-12-13T15:00:00Z");
    static final JsonMapper JSON = JsonMapper.builder().build();
    static final SecretKey V1 = testKey(0);
    static final SecretKey V2 = testKey(64);

    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();

    // ---------- TC-01 / TC-02 ----------

    @Test
    void tc01Tc02ProducerMaterialSurvivesSerializationAndIsRecoveredExactly() {
        Fixture f = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", NOW.plus(Duration.ofHours(48)));
        String producerHash = InvitationEventFixtures.sha256Hex(f.rawToken());
        assertTrue(InvitationTokenFormat.isWellFormed(f.rawToken()));

        // El JSON del productor es el que recorre Kafka; el consumidor lo vuelve a interpretar desde cero.
        Consumed consumed = ConsumedInvitations.consume(f.json(), NOW);
        // AAD compatible: los valores persistidos para reconstruirlo son exactamente los del productor.
        var aad = JSON.readTree(consumed.payload().getProtectedData()).get("aad");
        var produced = InvitationEncryptionContext.forCreatedEvent(f.eventId(), f.event().data());
        assertEquals(produced.eventId().toString(), aad.get("eventId").stringValue());
        assertEquals(produced.invitationId().toString(), aad.get("invitationId").stringValue());
        assertEquals(produced.companyId(), aad.get("companyId").longValue());
        assertEquals(produced.recipientEmail(), aad.get("recipientEmail").stringValue());
        assertEquals(produced.role(), aad.get("role").stringValue());
        assertEquals(produced.eventType(), aad.get("eventType").stringValue());
        assertEquals(produced.eventVersion(), aad.get("eventVersion").intValue());

        try (var token = resolve(consumed, keys("invitation-key-v1", V1, ""))) {
            assertEquals(f.rawToken(), read(token), "token idéntico al generado");
            assertEquals(producerHash, InvitationEventFixtures.sha256Hex(read(token)), "mismo tokenHash que persistió Company");
        }
        assertEquals(f.event().protectedToken().ciphertext(), JSON.readTree(consumed.payload().getProtectedData())
            .get("token").get("ciphertext").stringValue(), "ciphertext sin modificar manualmente");
    }

    // ---------- TC-04 / TC-05 ----------

    @Test
    void tc04RotationKeepsOldEventsDecryptableWhileTheOldKeyIsAuthorized() {
        // Company cifraba con v1 …
        Fixture before = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", NOW.plus(Duration.ofHours(48)));
        // … y su clave activa pasa a v2: los eventos nuevos llevan keyId v2.
        Fixture after = event("invitation-key-v2", V2, 42L, "luis@example.com", "VIEWER", NOW.plus(Duration.ofHours(48)));
        assertEquals("invitation-key-v1", before.event().protectedToken().keyId());
        assertEquals("invitation-key-v2", after.event().protectedToken().keyId());

        var rotated = keys("invitation-key-v2", V2, "invitation-key-v1:" + base64(V1));
        try (var a = resolve(ConsumedInvitations.consume(before.json(), NOW), rotated);
             var b = resolve(ConsumedInvitations.consume(after.json(), NOW), rotated)) {
            assertEquals(before.rawToken(), read(a));
            assertEquals(after.rawToken(), read(b));
        }
    }

    @Test
    void tc05RetiredKeyFailsSafelyWithoutTryingOtherKeys() {
        Fixture old = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", NOW.plus(Duration.ofHours(48)));
        var consumed = ConsumedInvitations.consume(old.json(), NOW);

        var e = assertThrows(InvitationDecryptionException.class, () -> resolve(consumed, keys("invitation-key-v2", V2, "")));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, e.failure());

        // Aunque otra clave autorizada tuviera exactamente el material correcto, no se usa: solo cuenta el keyId.
        var e2 = assertThrows(InvitationDecryptionException.class, () -> resolve(consumed, keys("invitation-key-v2", V1, "")));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, e2.failure());

        // Misma clave bajo el keyId correcto pero material distinto: el tag lo rechaza.
        var e3 = assertThrows(InvitationDecryptionException.class, () -> resolve(consumed, keys("invitation-key-v1", V2, "")));
        assertEquals(DecryptionFailure.INVALID_AUTHENTICATION_TAG, e3.failure());
    }

    // ---------- TC-06 ----------

    @Test
    void tc06SwappedCiphertextsBetweenRecipientsOrCompaniesAreNeverRecovered() {
        Fixture a = event("invitation-key-v1", V1, 10L, "ana@example.com", "CASHIER", NOW.plus(Duration.ofHours(48)));
        Fixture b = event("invitation-key-v1", V1, 20L, "luis@example.com", "ADMIN", NOW.plus(Duration.ofHours(24)));
        var ca = ConsumedInvitations.consume(a.json(), NOW);
        var cb = ConsumedInvitations.consume(b.json(), NOW);
        var keys = keys("invitation-key-v1", V1, "");

        // 1. protected_data completo de B en la notificación de A: los metadatos no coinciden.
        var whole = NotificationPayload.create(ca.notification().getId(), ca.payload().getTemplateData(),
            cb.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT,
            () -> resolve(new Consumed(ca.notification(), whole), keys));

        // 2. Solo el bloque token de B con el AAD de A: consistente con A, pero el tag no verifica.
        String mixed = withToken(ca.payload().getProtectedData(), cb.payload().getProtectedData());
        var onlyToken = NotificationPayload.create(ca.notification().getId(), ca.payload().getTemplateData(), mixed, NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG,
            () -> resolve(new Consumed(ca.notification(), onlyToken), keys));

        // 3. El evento de B reescrito con la empresa y el destinatario de A antes de consumirlo.
        String forged = InvitationEventFixtures.mutate(b.json(), root -> {
            InvitationEventFixtures.data(root).put("companyId", 10L);
            InvitationEventFixtures.data(root).put("recipientEmail", "ana@example.com");
        });
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG,
            () -> resolve(ConsumedInvitations.consume(forged, NOW), keys));
    }

    // ---------- TC-07 ----------

    @Test
    void tc07InstantPrecisionIsPreservedEndToEnd() {
        var keys = keys("invitation-key-v1", V1, "");
        for (String expiresAt : new String[] {"2026-12-15T20:00:00Z", "2026-12-15T20:00:00.100Z",
            "2026-12-15T20:00:00.123456Z", "2026-12-15T20:00:00.123456789Z", "2026-12-15T20:00:00.000000001Z"}) {
            Instant expires = Instant.parse(expiresAt);
            Fixture f = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", expires);
            var consumed = ConsumedInvitations.consume(f.json(), NOW);
            // Notification trunca a µs (precisión de PostgreSQL); el AAD conserva el instante original.
            assertEquals(expires.truncatedTo(ChronoUnit.MICROS), consumed.notification().getExpiresAt());
            assertEquals(expiresAt, JSON.readTree(consumed.payload().getProtectedData()).get("aad").get("expiresAt").stringValue());
            try (var token = resolve(consumed, keys)) {
                assertEquals(f.rawToken(), read(token), expiresAt);
            }
        }
    }

    // ---------- TC-08 ----------

    @Test
    void tc08ValidCharactersAreEncodedConsistently() {
        var keys = keys("invitation-key-v1", V1, "");
        String[] emails = {"ana.perez+ventas@example.com", "o'brien@example.co.uk", "user_1-x@sub.dominio-ejemplo.do",
            "ANA@EXAMPLE.COM", "a@b.io"};
        int i = 0;
        for (String role : CompanyInvitationCreatedEvent.INVITABLE_ROLES) {
            String email = emails[i++ % emails.length];
            Fixture f = event("invitation-key-v1", V1, Long.MAX_VALUE - i, email, role, NOW.plus(Duration.ofHours(1)));
            // Nombre de empresa con caracteres no ASCII: viaja en el JSON (no forma parte del AAD).
            String json = InvitationEventFixtures.mutate(f.json(),
                root -> InvitationEventFixtures.data(root).put("companyName", "Panadería Ñandú & Cía. — 🍞"));
            try (var token = resolve(ConsumedInvitations.consume(json, NOW), keys)) {
                assertEquals(f.rawToken(), read(token), role + " / " + email);
            }
        }
    }

    // ---------- apoyo ----------

    private Fixture event(String keyId, SecretKey key, long companyId, String email, String role, Instant expiresAt) {
        return InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), companyId, email, role,
            NOW.minusSeconds(30), expiresAt, keyId, key);
    }

    private ConfiguredDecryptionKeyProvider keys(String keyId, SecretKey key, String previous) {
        var p = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, keyId, base64(key), previous));
        assertEquals(ConfiguredDecryptionKeyProvider.State.AVAILABLE, p.state());
        return p;
    }

    private DecryptedInvitationToken resolve(Consumed c, ConfiguredDecryptionKeyProvider keys) {
        var repos = ConsumedInvitations.repositories(c.notification(), c.payload());
        return SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), ConsumedInvitations.fixed(NOW))
            .resolveInvitationToken(c.notification().getId(), null);
    }

    private static void assertFailure(DecryptionFailure expected, org.junit.jupiter.api.function.Executable call) {
        assertEquals(expected, assertThrows(InvitationDecryptionException.class, call).failure());
    }

    private static String withToken(String target, String source) {
        ObjectNode t = (ObjectNode) JSON.readTree(target);
        t.set("token", JSON.readTree(source).get("token"));
        return JSON.writeValueAsString(t);
    }

    static String read(DecryptedInvitationToken token) {
        return token.withToken(c -> new StringBuilder().append(c).toString());
    }
}
