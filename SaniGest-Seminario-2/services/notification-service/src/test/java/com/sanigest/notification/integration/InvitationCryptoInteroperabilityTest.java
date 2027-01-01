package com.sanigest.notification.integration;

import static com.sanigest.notification.support.InvitationEventFixtures.base64;
import static com.sanigest.notification.support.InvitationEventFixtures.testKey;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenFormat;
import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.entity.NotificationPayload;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider;
import com.sanigest.notification.security.DecryptedInvitationToken;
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
 * §34: Company Service encrypts, Notification Service decrypts.
 * <p>
 * Without a Maven dependency on Company Service: the producer is reproduced with its same shared pieces
 * ({@code InvitationTokenCipher.encrypt}, which is all that {@code InvitationTokenEncryptionService} does besides choosing
 * the active key; {@code InvitationEncryptionContext.forCreatedEvent}; and Jackson 3's default {@code JsonMapper}, like
 * {@code OutboxPayloadSerializer}). The tokens have the format of {@code InvitationTokenGenerator}.
 * On the consumer side everything is real code: {@code EventValidator}, {@code CompanyInvitationEventHandler},
 * {@code NotificationSecretResolver} and {@code InvitationTokenDecryptionService}. Company Service has the symmetric test
 * ({@code InvitationTokenEncryptionServiceTest}) with its real encryption service.
 * TC-03 (PostgreSQL) is in {@link InvitationDecryptionKafkaIntegrationTest}.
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
        Fixture fixture = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER",
            NOW.plus(Duration.ofHours(48)));
        String producerHash = InvitationEventFixtures.sha256Hex(fixture.rawToken());
        assertTrue(InvitationTokenFormat.isWellFormed(fixture.rawToken()));

        // The producer's JSON is the one that travels through Kafka; the consumer parses it again from scratch.
        Consumed consumed = ConsumedInvitations.consume(fixture.json(), NOW);
        // Compatible AAD: the values persisted to rebuild it are exactly the producer's.
        var authenticatedData = JSON.readTree(consumed.payload().getProtectedData()).get("aad");
        var produced = InvitationEncryptionContext.forCreatedEvent(fixture.eventId(), fixture.event().data());
        assertEquals(produced.eventId().toString(), authenticatedData.get("eventId").stringValue());
        assertEquals(produced.invitationId().toString(), authenticatedData.get("invitationId").stringValue());
        assertEquals(produced.companyId(), authenticatedData.get("companyId").longValue());
        assertEquals(produced.recipientEmail(), authenticatedData.get("recipientEmail").stringValue());
        assertEquals(produced.role(), authenticatedData.get("role").stringValue());
        assertEquals(produced.eventType(), authenticatedData.get("eventType").stringValue());
        assertEquals(produced.eventVersion(), authenticatedData.get("eventVersion").intValue());

        try (var token = resolve(consumed, keys("invitation-key-v1", V1, ""))) {
            assertEquals(fixture.rawToken(), read(token), "token identical to the generated one");
            assertEquals(producerHash, InvitationEventFixtures.sha256Hex(read(token)), "same tokenHash that Company persisted");
        }
        assertEquals(fixture.event().protectedToken().ciphertext(), JSON.readTree(consumed.payload().getProtectedData())
            .get("token").get("ciphertext").stringValue(), "ciphertext not modified by hand");
    }

    // ---------- TC-04 / TC-05 ----------

    @Test
    void tc04RotationKeepsOldEventsDecryptableWhileTheOldKeyIsAuthorized() {
        // Company was encrypting with v1 …
        Fixture before = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", NOW.plus(Duration.ofHours(48)));
        // … and its active key moves to v2: new events carry keyId v2.
        Fixture after = event("invitation-key-v2", V2, 42L, "luis@example.com", "VIEWER", NOW.plus(Duration.ofHours(48)));
        assertEquals("invitation-key-v1", before.event().protectedToken().keyId());
        assertEquals("invitation-key-v2", after.event().protectedToken().keyId());

        var rotated = keys("invitation-key-v2", V2, "invitation-key-v1:" + base64(V1));
        try (var firstDecryptedInvitationToken = resolve(ConsumedInvitations.consume(before.json(), NOW), rotated);
             var secondDecryptedInvitationToken = resolve(ConsumedInvitations.consume(after.json(), NOW), rotated)) {
            assertEquals(before.rawToken(), read(firstDecryptedInvitationToken));
            assertEquals(after.rawToken(), read(secondDecryptedInvitationToken));
        }
    }

    @Test
    void tc05RetiredKeyFailsSafelyWithoutTryingOtherKeys() {
        Fixture old = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", NOW.plus(Duration.ofHours(48)));
        var consumed = ConsumedInvitations.consume(old.json(), NOW);

        var exception = assertThrows(InvitationDecryptionException.class,
            () -> resolve(consumed, keys("invitation-key-v2", V2, "")));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, exception.failure());

        // Even if another authorized key had exactly the right material, it is not used: only the keyId counts.
        var secondException = assertThrows(InvitationDecryptionException.class,
            () -> resolve(consumed, keys("invitation-key-v2", V1, "")));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, secondException.failure());

        // Same key under the right keyId but different material: the tag rejects it.
        var thirdException = assertThrows(InvitationDecryptionException.class,
            () -> resolve(consumed, keys("invitation-key-v1", V2, "")));
        assertEquals(DecryptionFailure.INVALID_AUTHENTICATION_TAG, thirdException.failure());
    }

    // ---------- TC-06 ----------

    @Test
    void tc06SwappedCiphertextsBetweenRecipientsOrCompaniesAreNeverRecovered() {
        Fixture firstFixture = event("invitation-key-v1", V1, 10L, "ana@example.com", "CASHIER",
            NOW.plus(Duration.ofHours(48)));
        Fixture secondFixture = event("invitation-key-v1", V1, 20L, "luis@example.com", "ADMIN",
            NOW.plus(Duration.ofHours(24)));
        var firstConsumer = ConsumedInvitations.consume(firstFixture.json(), NOW);
        var secondConsumer = ConsumedInvitations.consume(secondFixture.json(), NOW);
        var keys = keys("invitation-key-v1", V1, "");

        // 1. B's complete protected_data in A's notification: the metadata does not match.
        var whole = NotificationPayload.create(firstConsumer.notification().getId(),
            firstConsumer.payload().getTemplateData(),
            secondConsumer.payload().getProtectedData(), NOW);
        assertFailure(DecryptionFailure.PAYLOAD_INTEGRITY_CONFLICT,
            () -> resolve(new Consumed(firstConsumer.notification(), whole), keys));

        // 2. Only B's token block with A's AAD: consistent with A, but the tag does not verify.
        String mixed = withToken(firstConsumer.payload().getProtectedData(),
            secondConsumer.payload().getProtectedData());
        var onlyToken = NotificationPayload.create(firstConsumer.notification().getId(),
            firstConsumer.payload().getTemplateData(), mixed, NOW);
        assertFailure(DecryptionFailure.INVALID_AUTHENTICATION_TAG,
            () -> resolve(new Consumed(firstConsumer.notification(), onlyToken), keys));

        // 3. B's event rewritten with A's company and recipient before consuming it.
        String forged = InvitationEventFixtures.mutate(secondFixture.json(), root -> {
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
            Fixture fixture = event("invitation-key-v1", V1, 42L, "ana@example.com", "CASHIER", expires);
            var consumed = ConsumedInvitations.consume(fixture.json(), NOW);
            // Notification truncates to µs (PostgreSQL's precision); the AAD keeps the original instant.
            assertEquals(expires.truncatedTo(ChronoUnit.MICROS), consumed.notification().getExpiresAt());
            assertEquals(expiresAt, JSON.readTree(consumed.payload().getProtectedData()).get("aad").get("expiresAt").stringValue());
            try (var token = resolve(consumed, keys)) {
                assertEquals(fixture.rawToken(), read(token), expiresAt);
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
            Fixture fixture = event("invitation-key-v1", V1, Long.MAX_VALUE - i, email, role,
                NOW.plus(Duration.ofHours(1)));
            // Company name with non-ASCII characters: it travels in the JSON (it is not part of the AAD).
            String json = InvitationEventFixtures.mutate(fixture.json(),
                root -> InvitationEventFixtures.data(root).put("companyName", "Panadería Ñandú & Cía. — 🍞"));
            try (var token = resolve(ConsumedInvitations.consume(json, NOW), keys)) {
                assertEquals(fixture.rawToken(), read(token), role + " / " + email);
            }
        }
    }

    // ---------- helpers ----------

    private Fixture event(String keyId, SecretKey key, long companyId, String email, String role, Instant expiresAt) {
        return InvitationEventFixtures.valid(UUID.randomUUID(), UUID.randomUUID(), companyId, email, role,
            NOW.minusSeconds(30), expiresAt, keyId, key);
    }

    private ConfiguredDecryptionKeyProvider keys(String keyId, SecretKey key, String previous) {
        var keyProvider = ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, keyId,
            base64(key), previous));
        assertEquals(ConfiguredDecryptionKeyProvider.State.AVAILABLE, keyProvider.state());
        return keyProvider;
    }

    private DecryptedInvitationToken resolve(Consumed consumed, ConfiguredDecryptionKeyProvider keys) {
        var repos = ConsumedInvitations.repositories(consumed.notification(), consumed.payload());
        return SecurityTestAccess.resolver(repos.notifications(), repos.payloads(),
            ConsumedInvitations.decryption(keys, registry), ConsumedInvitations.fixed(NOW))
            .resolveInvitationToken(consumed.notification().getId(), null);
    }

    private static void assertFailure(DecryptionFailure expected, org.junit.jupiter.api.function.Executable call) {
        assertEquals(expected, assertThrows(InvitationDecryptionException.class, call).failure());
    }

    private static String withToken(String target, String source) {
        ObjectNode node = (ObjectNode) JSON.readTree(target);
        node.set("token", JSON.readTree(source).get("token"));
        return JSON.writeValueAsString(node);
    }

    static String read(DecryptedInvitationToken token) {
        return token.withToken(characters -> new StringBuilder().append(characters).toString());
    }
}
