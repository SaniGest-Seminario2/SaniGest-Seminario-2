package com.sanigest.notification.security;

import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.notification.config.InvitationDecryptionProperties;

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
import com.sanigest.notification.enums.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;

/**
 * Claves de descifrado tomadas de la configuración ({@link InvitationDecryptionProperties}): la clave que Company
 * Service usa ahora y, durante una rotación, las anteriores aún autorizadas. Apto para desarrollo local; en
 * producción debe sustituirse por un gestor de secretos (ver docs/notification-invitation-decryption.md).
 * <p>
 * Estados ({@link #state()}):
 * <ul>
 *   <li>{@link State#DISABLED}: descifrado deshabilitado. No se leen claves.</li>
 *   <li>{@link State#AVAILABLE}: todas las claves configuradas son válidas.</li>
 *   <li>{@link State#MISCONFIGURED}: habilitado con una configuración inválida. No se carga <b>ninguna</b> clave
 *       (ni siquiera las válidas): una configuración a medias no debe parecer correcta. El servicio sigue
 *       arrancando y consumiendo eventos; la readiness pasa a DOWN y cada intento falla con
 *       KEY_PROVIDER_UNAVAILABLE.</li>
 * </ul>
 * Nunca genera claves, nunca usa una clave por defecto y nunca recurre a otra clave cuando falta la pedida. Los
 * mensajes de error nombran la propiedad, nunca su valor; {@link #toString()} solo muestra {@code keyId}s.
 */
public final class ConfiguredDecryptionKeyProvider implements DecryptionKeyProvider {

    public enum State { DISABLED, AVAILABLE, MISCONFIGURED }

    /** Mismo formato que exige Company Service al configurar su clave. */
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

    /** Nunca lanza por configuración inválida: devuelve un proveedor MISCONFIGURED con el motivo. */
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
        } catch (KeyConfigurationException e) {
            return new ConfiguredDecryptionKeyProvider(State.MISCONFIGURED, e.getMessage(), null, Map.of());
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

    /** Motivo de MISCONFIGURED (nombra la variable, nunca su valor); {@code null} en otro estado. */
    public String configurationError() {
        return configurationError;
    }

    /** {@code keyId}s autorizados (no son secretos). La primera es la clave actual de Company Service. */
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
            throw new KeyConfigurationException("INVITATION_DECRYPTION_PREVIOUS_KEYS admite como máximo "
                + MAX_PREVIOUS_KEYS + " claves");
        }
        for (String entry : entries) {
            String trimmed = entry.strip();
            int colon = trimmed.indexOf(':');
            // Base64 no contiene ':' y el keyId tampoco: exactamente un separador.
            if (colon <= 0 || colon != trimmed.lastIndexOf(':')) {
                throw new KeyConfigurationException(
                    "INVITATION_DECRYPTION_PREVIOUS_KEYS debe tener el formato keyId:base64[,keyId:base64]");
            }
            String keyId = requireKeyId(trimmed.substring(0, colon), "INVITATION_DECRYPTION_PREVIOUS_KEYS (keyId)");
            if (keys.containsKey(keyId)) {
                throw new KeyConfigurationException("keyId duplicado en la configuración de descifrado: " + keyId);
            }
            keys.put(keyId, parseKey(trimmed.substring(colon + 1), "INVITATION_DECRYPTION_PREVIOUS_KEYS (" + keyId + ")"));
        }
    }

    private static String requireKeyId(String keyId, String variable) {
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new KeyConfigurationException(variable + " debe tener entre 1 y 64 caracteres [A-Za-z0-9._-]");
        }
        return keyId;
    }

    private static SecretKey parseKey(String encoded, String variable) {
        if (encoded == null || encoded.isBlank()) {
            throw new KeyConfigurationException(variable + " no está configurada");
        }
        byte[] material;
        try {
            material = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException e) {
            // Sin el valor ni la causa: podrían contener parte de la clave.
            throw new KeyConfigurationException(variable + " no es Base64 válido");
        }
        try {
            if (material.length != InvitationTokenCipher.KEY_BYTES) {
                throw new KeyConfigurationException(variable + " debe decodificar exactamente 32 bytes");
            }
            return new SecretKeySpec(material, "AES");
        } finally {
            // SecretKeySpec guarda su propia copia.
            Arrays.fill(material, (byte) 0);
        }
    }

    private static final class KeyConfigurationException extends RuntimeException {
        KeyConfigurationException(String message) {
            super(message, null, false, false);
        }
    }
}
