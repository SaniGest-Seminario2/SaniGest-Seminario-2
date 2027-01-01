package com.sanigest.notification.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Decryption of invitation tokens ({@code notification.invitation.decryption.*}).
 * <p>
 * The algorithm, the key length, the nonce and the tag are <b>not</b> configurable: the shared contract
 * ({@code InvitationTokenCipher}) sets them, so that producer and consumer cannot diverge. Here there are only keys, which
 * come from environment variables or mounted secrets, never from versioned files.
 * <p>
 * It does not carry {@code @Validated}: an invalid configuration neither prevents startup nor stops the Inbox's
 * consumption; it leaves decryption unavailable and readiness DOWN (see {@code ConfiguredDecryptionKeyProvider}).
 *
 * @param enabled      enables decryption; {@code false} by default
 * @param keyId        {@code keyId} of the key that Company Service now uses to encrypt
 *                     ({@code INVITATION_ENCRYPTION_KEY_ID}, the same name as in Company Service)
 * @param key          that key, 32-byte AES in standard Base64 ({@code INVITATION_ENCRYPTION_KEY})
 * @param previousKeys earlier keys still authorized during a rotation, as
 *                     {@code keyId:base64[,keyId:base64...]} ({@code INVITATION_DECRYPTION_PREVIOUS_KEYS}); empty if there
 *                     are none
 */
@ConfigurationProperties("notification.invitation.decryption")
public record InvitationDecryptionProperties(boolean enabled, String keyId, String key, String previousKeys) {

    /** It never shows key material. */
    @Override
    public String toString() {
        return "InvitationDecryptionProperties[enabled=" + enabled + ", keyId=" + keyId + ", key=<redacted>, previousKeys="
            + (previousKeys == null || previousKeys.isBlank() ? "<none>" : "<redacted>") + "]";
    }
}
