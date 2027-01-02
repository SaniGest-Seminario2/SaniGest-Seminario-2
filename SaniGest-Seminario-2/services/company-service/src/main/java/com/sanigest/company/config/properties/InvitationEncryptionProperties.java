package com.sanigest.company.config.properties;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Active key for encrypting invitation tokens ({@code company.invitation.encryption.*}).
 * The values come from environment variables or secrets ({@code INVITATION_ENCRYPTION_KEY},
 * {@code INVITATION_ENCRYPTION_KEY_ID}); never from versioned files. The validation happens in
 * {@code ConfiguredInvitationEncryptionKeyProvider}, which prevents startup without a valid key.
 *
 * @param keyId the key's identifier (stored with each encrypted token to allow rotation)
 * @param key   32-byte AES key encoded in Base64
 */
@ConfigurationProperties("company.invitation.encryption")
public record InvitationEncryptionProperties(String keyId, String key) {

    /** It never shows the key. */
    @Override
    public String toString() {
        return "InvitationEncryptionProperties[keyId=" + keyId + ", key=<redacted>]";
    }
}
