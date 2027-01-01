package com.sanigest.notification.security;

import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.notification.config.properties.InvitationDecryptionProperties;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;

import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;

/**
 * Decryption keys taken from the configuration ({@link InvitationDecryptionProperties}): the key Company Service
 * uses now and, during a rotation, the earlier ones still authorized. Suitable for local development; in
 * production it must be replaced by a secrets manager (see docs/notification-invitation-decryption.md).
 * <p>
 * States ({@link #state()}):
 * <ul>
 *   <li>{@link State#DISABLED}: decryption disabled. No keys are read.</li>
 *   <li>{@link State#AVAILABLE}: all the configured keys are valid.</li>
 *   <li>{@link State#MISCONFIGURED}: enabled with an invalid configuration. <b>No</b> key is loaded
 *       (not even the valid ones): a half-done configuration must not look correct. The service still
 *       starts and consumes events; readiness goes DOWN and each attempt fails with
 *       KEY_PROVIDER_UNAVAILABLE.</li>
 * </ul>
 * It never generates keys, never uses a default key and never falls back to another key when the requested one is
 * missing. The error messages name the property, never its value; {@link #toString()} only shows {@code keyId}s.
 */
public final class ConfiguredDecryptionKeyProvider implements DecryptionKeyProvider {

    public enum State { DISABLED, AVAILABLE, MISCONFIGURED }

    /** Same format Company Service requires when configuring its key. */
    static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");
    static final int MAX_PREVIOUS_KEYS = 10;

    private final State state;
    private final String configurationError;
    private final String currentKeyId;
    private final Map<String, SecretKey> keys;

    private ConfiguredDecryptionKeyProvider(State state, String configurationError, String currentKeyId,
                                            Map<String, SecretKey> keys) {
        this.state = state;
        this.configurationError = configurationError;
        this.currentKeyId = currentKeyId;
        this.keys = Collections.unmodifiableMap(keys);
    }

    /** It never throws because of an invalid configuration: it returns a MISCONFIGURED provider with the reason. */
    public static ConfiguredDecryptionKeyProvider from(InvitationDecryptionProperties properties) {
        Objects.requireNonNull(properties, "properties");
        if (!properties.enabled()) {
            return new ConfiguredDecryptionKeyProvider(State.DISABLED, null, null, Map.of());
        }
        try {
            var keys = new LinkedHashMap<String, SecretKey>();
            String current = requireKeyId(properties.keyId(), "INVITATION_ENCRYPTION_KEY_ID");
            keys.put(current, parseKey(properties.key(), "INVITATION_ENCRYPTION_KEY"));
            parsePrevious(properties.previousKeys(), keys);
            return new ConfiguredDecryptionKeyProvider(State.AVAILABLE, null, current, keys);
        } catch (KeyConfigurationException exception) {
            return new ConfiguredDecryptionKeyProvider(State.MISCONFIGURED, exception.getMessage(), null, Map.of());
        }
    }

    @Override
    public SecretKey resolveDecryptionKey(String keyId) {
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_KEY_ID);
        }
        if (state != State.AVAILABLE) {
            throw new InvitationDecryptionException(DecryptionFailure.KEY_PROVIDER_UNAVAILABLE);
        }
        SecretKey key = keys.get(keyId);
        if (key == null) {
            throw new InvitationDecryptionException(DecryptionFailure.DECRYPTION_KEY_NOT_FOUND);
        }
        return key;
    }

    public State state() {
        return state;
    }

    /** Reason of MISCONFIGURED (it names the variable, never its value); {@code null} in another state. */
    public String configurationError() {
        return configurationError;
    }

    /** Authorized {@code keyId}s (they are not secrets). The first one is Company Service's current key. */
    public Set<String> authorizedKeyIds() {
        return keys.keySet();
    }

    public String currentKeyId() {
        return currentKeyId;
    }

    @Override
    public String toString() {
        return "ConfiguredDecryptionKeyProvider[state=" + state + ", keyIds=" + keys.keySet() + "]";
    }

    private static void parsePrevious(String value, Map<String, SecretKey> keys) {
        if (value == null || value.isBlank()) {
            return;
        }
        String[] entries = value.split(",", -1);
        if (entries.length > MAX_PREVIOUS_KEYS) {
            throw new KeyConfigurationException("INVITATION_DECRYPTION_PREVIOUS_KEYS allows at most "
                + MAX_PREVIOUS_KEYS + " claves");
        }
        for (String entry : entries) {
            String trimmed = entry.strip();
            int colon = trimmed.indexOf(':');
            // Base64 does not contain ':' and neither does the keyId: exactly one separator.
            if (colon <= 0 || colon != trimmed.lastIndexOf(':')) {
                throw new KeyConfigurationException(
                    "INVITATION_DECRYPTION_PREVIOUS_KEYS must have the format keyId:base64[,keyId:base64]");
            }
            String keyId = requireKeyId(trimmed.substring(0, colon), "INVITATION_DECRYPTION_PREVIOUS_KEYS (keyId)");
            if (keys.containsKey(keyId)) {
                throw new KeyConfigurationException("duplicate keyId in the decryption configuration: " + keyId);
            }
            keys.put(keyId, parseKey(trimmed.substring(colon + 1), "INVITATION_DECRYPTION_PREVIOUS_KEYS (" + keyId + ")"));
        }
    }

    private static String requireKeyId(String keyId, String variable) {
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new KeyConfigurationException(variable + " must have between 1 and 64 characters [A-Za-z0-9._-]");
        }
        return keyId;
    }

    private static SecretKey parseKey(String encoded, String variable) {
        if (encoded == null || encoded.isBlank()) {
            throw new KeyConfigurationException(variable + " is not configured");
        }
        byte[] material;
        try {
            material = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException exception) {
            // Without the value or the cause: they could contain part of the key.
            throw new KeyConfigurationException(variable + " is not valid Base64");
        }
        try {
            if (material.length != InvitationTokenCipher.KEY_BYTES) {
                throw new KeyConfigurationException(variable + " must decode to exactly 32 bytes");
            }
            return new SecretKeySpec(material, "AES");
        } finally {
            // SecretKeySpec keeps its own copy.
            Arrays.fill(material, (byte) 0);
        }
    }

    private static final class KeyConfigurationException extends RuntimeException {
        KeyConfigurationException(String message) {
            super(message, null, false, false);
        }
    }
}
