package com.sanigest.company.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Clave activa para cifrar tokens de invitación ({@code company.invitation.encryption.*}).
 * Los valores llegan de variables de entorno o secretos ({@code INVITATION_ENCRYPTION_KEY},
 * {@code INVITATION_ENCRYPTION_KEY_ID}); nunca de archivos versionados. La validación ocurre en
 * {@code ConfiguredInvitationEncryptionKeyProvider}, que impide arrancar sin una clave válida.
 *
 * @param keyId identificador de la clave (se guarda junto a cada token cifrado para permitir rotación)
 * @param key   clave AES de 32 bytes codificada en Base64
 */
@ConfigurationProperties("company.invitation.encryption")
public record InvitationEncryptionProperties(String keyId, String key) {

    /** Nunca muestra la clave. */
    @Override
    public String toString() {
        return "InvitationEncryptionProperties[keyId=" + keyId + ", key=<redacted>]";
    }
}
