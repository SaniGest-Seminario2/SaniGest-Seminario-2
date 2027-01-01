package com.sanigest.company.security;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.config.InvitationEncryptionProperties;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.contract.company.event.InvitationTokenCryptoException;
import com.sanigest.contract.company.event.InvitationTokenFormat;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import tools.jackson.databind.json.JsonMapper;
import com.sanigest.company.dtos.InvitationEncryptionKey;

class InvitationTokenEncryptionServiceTest {

    /** TEST ONLY key (bytes 0..31). */
    private static final String TEST_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    private final ConfiguredInvitationEncryptionKeyProvider keys =
        new ConfiguredInvitationEncryptionKeyProvider(new InvitationEncryptionProperties("test-key-v1", TEST_KEY));
    private final InvitationTokenEncryptionService service = new InvitationTokenEncryptionService(keys);
    private final String token = new InvitationTokenGenerator().generate().rawToken();
    private final InvitationEncryptionContext context = new InvitationEncryptionContext(UUID.randomUUID(),
        UUID.randomUUID(), 10L, "usuario@example.com", "company.invitation.created", 1, "CASHIER",
        Instant.parse("2026-12-15T20:00:00Z"));

    @Test
    void encryptsWithTheActiveKeyAndCanBeRecoveredByTheAuthorizedHolder() {
        var encrypted = service.encrypt(token, context);

        assertEquals("test-key-v1", encrypted.keyId());
        assertEquals("AES-256-GCM", encrypted.algorithm());
        var key = keys.findKey(encrypted.keyId()).orElseThrow().key();
        assertEquals(token, InvitationTokenCipher.decrypt(key, encrypted, context));
    }

    @Test
    void neverExposesTheTokenInItsOutputOrRepresentations() {
        var encrypted = service.encrypt(token, context);

        assertFalse(encrypted.ciphertext().contains(token));
        assertFalse(encrypted.toString().contains(encrypted.ciphertext()));
        String json = JsonMapper.builder().build().writeValueAsString(encrypted);
        assertFalse(json.contains(token));
        assertFalse(keys.activeKey().toString().contains(TEST_KEY));
        assertFalse(new InvitationEncryptionProperties("k", TEST_KEY).toString().contains(TEST_KEY));
    }

    @Test
    void cryptoFailuresBecomeInternalErrorsWithoutDetails() {
        InvitationEncryptionKeyProvider broken = new InvitationEncryptionKeyProvider() {
            @Override public InvitationEncryptionKey activeKey() {
                return new InvitationEncryptionKey("bad", new SecretKeySpec(new byte[16], "AES"));
            }
            @Override public Optional<InvitationEncryptionKey> findKey(String keyId) { return Optional.empty(); }
        };

        var exception = assertThrows(ServiceException.class,
            () -> new InvitationTokenEncryptionService(broken).encrypt(token, context));
        assertEquals(ErrorCode.INTERNAL, exception.getCode());
        assertFalse(exception.getMessage().contains(token));
    }

    /**
     * §34 TC-01/TC-04 (producer side): Company Service's real service produces material that the consumer's path
     * (Notification Service: {@code InvitationTokenCipher.decryptToBytes} + {@code InvitationTokenFormat}) accepts
     * after traveling as JSON, and the recovered token corresponds to the persisted {@code tokenHash}.
     */
    @Test
    void producerOutputIsAcceptedByTheConsumerContractAfterJsonAndMatchesTheStoredHash() {
        var generator = new InvitationTokenGenerator();
        var generated = generator.generate();
        var data = new CompanyInvitationCreatedEvent.Data(UUID.randomUUID(), 10L, "Comercial del Caribe",
            "usuario@example.com", "CASHIER", UUID.randomUUID(), Instant.parse("2026-12-15T20:00:00.123456789Z"));
        UUID eventId = UUID.randomUUID();
        var event = CompanyInvitationCreatedEvent.of(eventId, Instant.parse("2026-12-13T20:00:00Z"), data,
            service.encrypt(generated.rawToken(), InvitationEncryptionContext.forCreatedEvent(eventId, data)));

        // Same serialization as OutboxPayloadSerializer; the consumer rebuilds the AAD from the event it read.
        var mapper = JsonMapper.builder().build();
        var read = mapper.readValue(mapper.writeValueAsString(event), CompanyInvitationCreatedEvent.class);
        var key = keys.findKey(read.protectedToken().keyId()).orElseThrow().key();
        byte[] recovered = InvitationTokenCipher.decryptToBytes(key, read.protectedToken(), InvitationEncryptionContext.of(read));

        assertTrue(InvitationTokenFormat.isWellFormed(recovered), "format accepted by the consumer");
        assertTrue(generator.matches(new String(recovered, java.nio.charset.StandardCharsets.US_ASCII), generated.tokenHash()));
    }

    @Test
    void afterRotationNewEventsUseTheNewKeyIdAndOldOnesKeepTheirs() {
        var keyProvider =
            new ConfiguredInvitationEncryptionKeyProvider(new InvitationEncryptionProperties("invitation-key-v1",
                TEST_KEY));
        var configuredInvitationEncryptionKeyProvider =
            new ConfiguredInvitationEncryptionKeyProvider(new InvitationEncryptionProperties("invitation-key-v2",
            java.util.Base64.getEncoder().encodeToString(new byte[] {
                1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32})));
        var before = new InvitationTokenEncryptionService(keyProvider).encrypt(token, context);
        var after = new InvitationTokenEncryptionService(configuredInvitationEncryptionKeyProvider)
            .encrypt(token, context);

        assertEquals("invitation-key-v1", before.keyId());
        assertEquals("invitation-key-v2", after.keyId());
        // Each material is only decrypted with the key of its keyId.
        assertEquals(token, InvitationTokenCipher.decrypt(keyProvider.activeKey().key(), before, context));
        assertEquals(token, InvitationTokenCipher.decrypt(configuredInvitationEncryptionKeyProvider.activeKey().key(),
            after, context));
        assertThrows(InvitationTokenCryptoException.class,
            () -> InvitationTokenCipher.decrypt(configuredInvitationEncryptionKeyProvider.activeKey().key(), before,
                context));
    }

    @Test
    void providerExposesOnlyTheConfiguredKeyId() {
        assertTrue(keys.findKey("test-key-v1").isPresent());
        assertTrue(keys.findKey("otra").isEmpty());
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "no-es-base64!!", "AAECAwQFBgcICQoLDA0ODxA=", "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8gIQ=="})
    void providerRefusesToStartWithoutAValid256BitKey(String key) {
        var exception = assertThrows(IllegalStateException.class,
            () -> new ConfiguredInvitationEncryptionKeyProvider(new InvitationEncryptionProperties("k1", key)));
        if (key != null && !key.isBlank()) {
            assertFalse(exception.getMessage().contains(key), "The message must not include the key");
        }
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"con espacios", "demasiado-largo-0123456789-0123456789-0123456789-0123456789-0123456789"})
    void providerRejectsInvalidKeyIds(String keyId) {
        assertThrows(IllegalStateException.class,
            () -> new ConfiguredInvitationEncryptionKeyProvider(new InvitationEncryptionProperties(keyId, TEST_KEY)));
    }
}
