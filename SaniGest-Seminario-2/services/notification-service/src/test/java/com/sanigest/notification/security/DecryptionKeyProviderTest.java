package com.sanigest.notification.security;

import static com.sanigest.notification.support.InvitationEventFixtures.base64;
import static com.sanigest.notification.support.InvitationEventFixtures.testKey;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider.State;

import java.util.Base64;
import java.util.List;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;

/** §29: key provider. Only SYNTHETIC test keys; nothing depends on the developer's local keys. */
class DecryptionKeyProviderTest {

    static final SecretKey V1 = testKey(0);
    static final SecretKey V2 = testKey(64);
    static final SecretKey V3 = testKey(128);

    static ConfiguredDecryptionKeyProvider provider(String keyId, String key, String previous) {
        return ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, keyId, key, previous));
    }

    @Test
    void tc01Tc02Tc12ResolvesTheConfiguredKeyByKeyId() {
        var keyProvider = provider("invitation-key-v1", base64(V1), "");
        assertEquals(State.AVAILABLE, keyProvider.state());
        assertNull(keyProvider.configurationError());
        assertEquals("invitation-key-v1", keyProvider.currentKeyId());
        assertArrayEquals(V1.getEncoded(), keyProvider.resolveDecryptionKey("invitation-key-v1").getEncoded());
        assertEquals("AES", keyProvider.resolveDecryptionKey("invitation-key-v1").getAlgorithm());
    }

    @Test
    void tc09ResolvesAuthorizedPreviousKeysEachByItsOwnId() {
        var keyProvider = provider("invitation-key-v3", base64(V3),
            " invitation-key-v2:" + base64(V2) + " , invitation-key-v1:" + base64(V1));
        assertEquals(State.AVAILABLE, keyProvider.state());
        assertEquals(List.of("invitation-key-v3", "invitation-key-v2", "invitation-key-v1"),
            List.copyOf(keyProvider.authorizedKeyIds()));
        assertArrayEquals(V1.getEncoded(), keyProvider.resolveDecryptionKey("invitation-key-v1").getEncoded());
        assertArrayEquals(V2.getEncoded(), keyProvider.resolveDecryptionKey("invitation-key-v2").getEncoded());
        assertArrayEquals(V3.getEncoded(), keyProvider.resolveDecryptionKey("invitation-key-v3").getEncoded());
    }

    @Test
    void tc03Tc04RejectsNullBlankAndMalformedKeyIds() {
        var keyProvider = provider("invitation-key-v1", base64(V1), null);
        for (String keyId : new String[] {null, "", " ", "../etc/passwd", "file:/run/secrets/x", "http://kms/x",
            "a".repeat(65), "key id", "clave-ñ"}) {
            var exception = assertThrows(InvitationDecryptionException.class,
                () -> keyProvider.resolveDecryptionKey(keyId));
            assertEquals(DecryptionFailure.INVALID_KEY_ID, exception.failure(), String.valueOf(keyId));
            assertFalse(exception.retryable());
        }
    }

    @Test
    void tc05Tc10Tc11UnknownKeyIdFailsWithoutFallbackOrGeneration() {
        var keyProvider = provider("invitation-key-v2", base64(V2), "");
        var exception = assertThrows(InvitationDecryptionException.class,
            () -> keyProvider.resolveDecryptionKey("invitation-key-v1"));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, exception.failure());
        assertTrue(exception.retryable(), "a key not provisioned yet can be fixed operationally");
        // Without effects: no new key was added nor was the existing one changed.
        assertEquals(List.of("invitation-key-v2"), List.copyOf(keyProvider.authorizedKeyIds()));
        assertArrayEquals(V2.getEncoded(), keyProvider.resolveDecryptionKey("invitation-key-v2").getEncoded());
        assertThrows(UnsupportedOperationException.class, () -> keyProvider.authorizedKeyIds().add("x"));
    }

    @Test
    void tc06Tc07Tc13InvalidConfigurationLeavesTheProviderMisconfiguredWithoutAnyKey() {
        String shortKey = Base64.getEncoder().encodeToString(new byte[16]);
        String longKey = Base64.getEncoder().encodeToString(new byte[33]);
        String[][] invalid = {
            {"invitation-key-v1", "no-es-base64!!", ""},
            {"invitation-key-v1", shortKey, ""},
            {"invitation-key-v1", longKey, ""},
            {"invitation-key-v1", "", ""},
            {"invitation-key-v1", null, ""},
            {"", base64(V1), ""},
            {null, base64(V1), ""},
            {"clave con espacios", base64(V1), ""},
            // Malformed earlier key: the whole configuration is invalidated, the valid key too.
            {"invitation-key-v2", base64(V2), "invitation-key-v1"},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:" + shortKey},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:%%%"},
            {"invitation-key-v2", base64(V2), ":" + base64(V1)},
            {"invitation-key-v2", base64(V2), "a:b:" + base64(V1)},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:" + base64(V1) + ","},
            {"invitation-key-v2", base64(V2), "invitation-key-v2:" + base64(V1)},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:" + base64(V1) + ",invitation-key-v1:" + base64(V3)},
        };
        for (String[] invalidCase : invalid) {
            var keyProvider = provider(invalidCase[0], invalidCase[1], invalidCase[2]);
            assertEquals(State.MISCONFIGURED, keyProvider.state(),
                String.join(" | ", String.valueOf(invalidCase[0]), String.valueOf(invalidCase[2])));
            assertNotNull(keyProvider.configurationError());
            assertTrue(keyProvider.authorizedKeyIds().isEmpty());
            var exception = assertThrows(InvitationDecryptionException.class,
                () -> keyProvider.resolveDecryptionKey("invitation-key-v2"));
            assertEquals(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE, exception.failure());
            assertTrue(exception.retryable());
            assertNoKeyMaterial(keyProvider.configurationError());
            assertNoKeyMaterial(keyProvider.toString());
        }
    }

    @Test
    void tooManyPreviousKeysIsRejected() {
        var previous = new StringBuilder();
        for (int i = 0; i <= ConfiguredDecryptionKeyProvider.MAX_PREVIOUS_KEYS; i++) {
            if (i > 0) previous.append(',');
            previous.append("k").append(i).append(':').append(base64(testKey(i)));
        }
        assertEquals(State.MISCONFIGURED, provider("current", base64(V1), previous.toString()).state());
    }

    @Test
    void tc08KeyAlgorithmIsAlwaysAes256() {
        // The provider only builds 32-byte AES keys; a key of another algorithm returned by a future provider is
        // rejected by the decryption (see InvitationTokenDecryptionServiceTest).
        var key = provider("invitation-key-v1", base64(V1), "").resolveDecryptionKey("invitation-key-v1");
        assertEquals("AES", key.getAlgorithm());
        assertEquals(32, key.getEncoded().length);
    }

    @Test
    void tc14DisabledProviderLoadsNothingAndRefusesEveryKey() {
        var keyProvider = ConfiguredDecryptionKeyProvider.from(
            new InvitationDecryptionProperties(false, "invitation-key-v1", base64(V1), ""));
        assertEquals(State.DISABLED, keyProvider.state());
        assertTrue(keyProvider.authorizedKeyIds().isEmpty());
        var exception = assertThrows(InvitationDecryptionException.class,
            () -> keyProvider.resolveDecryptionKey("invitation-key-v1"));
        assertEquals(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE, exception.failure());
        // Disabled, it does not require keys either.
        assertEquals(State.DISABLED, ConfiguredDecryptionKeyProvider.from(
            new InvitationDecryptionProperties(false, null, null, null)).state());
    }

    @Test
    void tc15NoKeyMaterialInToStringOrErrors() {
        String secret = base64(V1);
        var props = new InvitationDecryptionProperties(true, "invitation-key-v1", secret, "invitation-key-v0:" + base64(V2));
        assertFalse(props.toString().contains(secret));
        assertFalse(props.toString().contains(base64(V2)));
        var keyProvider = ConfiguredDecryptionKeyProvider.from(props);
        assertFalse(keyProvider.toString().contains(secret));
        var exception = assertThrows(InvitationDecryptionException.class,
            () -> keyProvider.resolveDecryptionKey("otra"));
        assertFalse(exception.getMessage().contains(secret));
        assertEquals(0, exception.getStackTrace().length, "no stack trace: material is neither logged nor chained");

        var bad = provider("invitation-key-v1", secret.substring(0, 20) + "!!", "");
        assertFalse(bad.configurationError().contains(secret.substring(0, 20)));
    }

    private static void assertNoKeyMaterial(String text) {
        for (SecretKey secretKey : new SecretKey[] {V1, V2, V3}) {
            assertFalse(text.contains(base64(secretKey)), text);
            assertFalse(text.contains(base64(secretKey).substring(0, 16)), text);
        }
    }
}
