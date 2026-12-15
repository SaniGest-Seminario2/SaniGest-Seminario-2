package com.sanigest.notification.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Descifrado de tokens de invitación ({@code notification.invitation.decryption.*}).
 * <p>
 * El algoritmo, la longitud de clave, el nonce y el tag <b>no</b> son configurables: los fija el contrato compartido
 * ({@code InvitationTokenCipher}), para que productor y consumidor no puedan divergir. Aquí solo hay claves, que
 * llegan por variables de entorno o secretos montados, nunca de archivos versionados.
 * <p>
 * No lleva {@code @Validated}: una configuración inválida no impide arrancar ni detiene el consumo del Inbox; deja el
 * descifrado no disponible y la readiness en DOWN (ver {@code ConfiguredDecryptionKeyProvider}).
 *
 * @param enabled      habilita el descifrado; por defecto {@code false}
 * @param keyId        {@code keyId} de la clave que Company Service usa ahora para cifrar
 *                     ({@code INVITATION_ENCRYPTION_KEY_ID}, el mismo nombre que en Company Service)
 * @param key          esa clave, AES de 32 bytes en Base64 estándar ({@code INVITATION_ENCRYPTION_KEY})
 * @param previousKeys claves anteriores aún autorizadas durante una rotación, como
 *                     {@code keyId:base64[,keyId:base64...]} ({@code INVITATION_DECRYPTION_PREVIOUS_KEYS}); vacío si no hay
 */
@ConfigurationProperties("notification.invitation.decryption")
public record InvitationDecryptionProperties(boolean enabled, String keyId, String key, String previousKeys) {

    /** Nunca muestra material de claves. */
    @Override
    public String toString() {
        return "InvitationDecryptionProperties[enabled=" + enabled + ", keyId=" + keyId + ", key=<redacted>, previousKeys="
            + (previousKeys == null || previousKeys.isBlank() ? "<none>" : "<redacted>") + "]";
    }
}
