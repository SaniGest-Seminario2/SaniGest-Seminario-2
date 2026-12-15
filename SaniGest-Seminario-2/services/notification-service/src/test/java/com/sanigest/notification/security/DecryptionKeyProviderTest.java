package com.sanigest.notification.security;

import static com.sanigest.notification.support.InvitationEventFixtures.base64;
import static com.sanigest.notification.support.InvitationEventFixtures.testKey;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.notification.config.InvitationDecryptionProperties;
import com.sanigest.notification.security.ConfiguredDecryptionKeyProvider.State;

import java.util.Base64;
import java.util.List;

import javax.crypto.SecretKey;

import org.junit.jupiter.api.Test;
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;

/** §29: proveedor de claves. Solo claves SINTÉTICAS de prueba; nada depende de claves locales del desarrollador. */
class DecryptionKeyProviderTest {

    static final SecretKey V1 = testKey(0);
    static final SecretKey V2 = testKey(64);
    static final SecretKey V3 = testKey(128);

    static ConfiguredDecryptionKeyProvider provider(String keyId, String key, String previous) {
        return ConfiguredDecryptionKeyProvider.from(new InvitationDecryptionProperties(true, keyId, key, previous));
    }

    @Test
    void tc01Tc02Tc12ResolvesTheConfiguredKeyByKeyId() {
        var p = provider("invitation-key-v1", base64(V1), "");
        assertEquals(State.AVAILABLE, p.state());
        assertNull(p.configurationError());
        assertEquals("invitation-key-v1", p.currentKeyId());
        assertArrayEquals(V1.getEncoded(), p.resolveDecryptionKey("invitation-key-v1").getEncoded());
        assertEquals("AES", p.resolveDecryptionKey("invitation-key-v1").getAlgorithm());
    }

    @Test
    void tc09ResolvesAuthorizedPreviousKeysEachByItsOwnId() {
        var p = provider("invitation-key-v3", base64(V3),
            " invitation-key-v2:" + base64(V2) + " , invitation-key-v1:" + base64(V1));
        assertEquals(State.AVAILABLE, p.state());
        assertEquals(List.of("invitation-key-v3", "invitation-key-v2", "invitation-key-v1"), List.copyOf(p.authorizedKeyIds()));
        assertArrayEquals(V1.getEncoded(), p.resolveDecryptionKey("invitation-key-v1").getEncoded());
        assertArrayEquals(V2.getEncoded(), p.resolveDecryptionKey("invitation-key-v2").getEncoded());
        assertArrayEquals(V3.getEncoded(), p.resolveDecryptionKey("invitation-key-v3").getEncoded());
    }

    @Test
    void tc03Tc04RejectsNullBlankAndMalformedKeyIds() {
        var p = provider("invitation-key-v1", base64(V1), null);
        for (String keyId : new String[] {null, "", " ", "../etc/passwd", "file:/run/secrets/x", "http://kms/x",
            "a".repeat(65), "key id", "clave-ñ"}) {
            var e = assertThrows(InvitationDecryptionException.class, () -> p.resolveDecryptionKey(keyId));
            assertEquals(DecryptionFailure.INVALID_KEY_ID, e.failure(), String.valueOf(keyId));
            assertFalse(e.retryable());
        }
    }

    @Test
    void tc05Tc10Tc11UnknownKeyIdFailsWithoutFallbackOrGeneration() {
        var p = provider("invitation-key-v2", base64(V2), "");
        var e = assertThrows(InvitationDecryptionException.class, () -> p.resolveDecryptionKey("invitation-key-v1"));
        assertEquals(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND, e.failure());
        assertTrue(e.retryable(), "una clave aún no provisionada puede corregirse operativamente");
        // Sin efectos: no se añadió ninguna clave nueva ni se cambió la existente.
        assertEquals(List.of("invitation-key-v2"), List.copyOf(p.authorizedKeyIds()));
        assertArrayEquals(V2.getEncoded(), p.resolveDecryptionKey("invitation-key-v2").getEncoded());
        assertThrows(UnsupportedOperationException.class, () -> p.authorizedKeyIds().add("x"));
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
            // Previa mal formada: la configuración completa se invalida, también la clave válida.
            {"invitation-key-v2", base64(V2), "invitation-key-v1"},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:" + shortKey},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:%%%"},
            {"invitation-key-v2", base64(V2), ":" + base64(V1)},
            {"invitation-key-v2", base64(V2), "a:b:" + base64(V1)},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:" + base64(V1) + ","},
            {"invitation-key-v2", base64(V2), "invitation-key-v2:" + base64(V1)},
            {"invitation-key-v2", base64(V2), "invitation-key-v1:" + base64(V1) + ",invitation-key-v1:" + base64(V3)},
        };
        for (String[] c : invalid) {
            var p = provider(c[0], c[1], c[2]);
            assertEquals(State.MISCONFIGURED, p.state(), String.join(" | ", String.valueOf(c[0]), String.valueOf(c[2])));
            assertNotNull(p.configurationError());
            assertTrue(p.authorizedKeyIds().isEmpty());
            var e = assertThrows(InvitationDecryptionException.class, () -> p.resolveDecryptionKey("invitation-key-v2"));
            assertEquals(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE, e.failure());
            assertTrue(e.retryable());
            assertNoKeyMaterial(p.configurationError());
            assertNoKeyMaterial(p.toString());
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
        // El proveedor solo construye claves AES de 32 bytes; una clave de otro algoritmo devuelta por un proveedor
        // futuro la rechaza el descifrado (ver InvitationTokenDecryptionServiceTest).
        var key = provider("invitation-key-v1", base64(V1), "").resolveDecryptionKey("invitation-key-v1");
        assertEquals("AES", key.getAlgorithm());
        assertEquals(32, key.getEncoded().length);
    }

    @Test
    void tc14DisabledProviderLoadsNothingAndRefusesEveryKey() {
        var p = ConfiguredDecryptionKeyProvider.from(
            new InvitationDecryptionProperties(false, "invitation-key-v1", base64(V1), ""));
        assertEquals(State.DISABLED, p.state());
        assertTrue(p.authorizedKeyIds().isEmpty());
        var e = assertThrows(InvitationDecryptionException.class, () -> p.resolveDecryptionKey("invitation-key-v1"));
        assertEquals(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE, e.failure());
        // Deshabilitado tampoco exige claves.
        assertEquals(State.DISABLED, ConfiguredDecryptionKeyProvider.from(
            new InvitationDecryptionProperties(false, null, null, null)).state());
    }

    @Test
    void tc15NoKeyMaterialInToStringOrErrors() {
        String secret = base64(V1);
        var props = new InvitationDecryptionProperties(true, "invitation-key-v1", secret, "invitation-key-v0:" + base64(V2));
        assertFalse(props.toString().contains(secret));
        assertFalse(props.toString().contains(base64(V2)));
        var p = ConfiguredDecryptionKeyProvider.from(props);
        assertFalse(p.toString().contains(secret));
        var e = assertThrows(InvitationDecryptionException.class, () -> p.resolveDecryptionKey("otra"));
        assertFalse(e.getMessage().contains(secret));
        assertEquals(0, e.getStackTrace().length, "sin stack trace: no se registra ni se encadena material");

        var bad = provider("invitation-key-v1", secret.substring(0, 20) + "!!", "");
        assertFalse(bad.configurationError().contains(secret.substring(0, 20)));
    }

    private static void assertNoKeyMaterial(String text) {
        for (SecretKey k : new SecretKey[] {V1, V2, V3}) {
            assertFalse(text.contains(base64(k)), text);
            assertFalse(text.contains(base64(k).substring(0, 16)), text);
        }
    }
}
