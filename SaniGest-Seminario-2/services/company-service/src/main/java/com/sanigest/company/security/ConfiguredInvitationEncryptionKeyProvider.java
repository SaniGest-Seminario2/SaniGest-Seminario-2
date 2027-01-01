package com.sanigest.company.security;

import com.sanigest.company.config.InvitationEncryptionProperties;
import com.sanigest.contract.company.event.InvitationTokenCipher;

import java.util.Arrays;
import java.util.Base64;
import java.util.Optional;
import java.util.regex.Pattern;

import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;
import com.sanigest.company.dtos.InvitationEncryptionKey;

/**
 * Single key taken from {@code company.invitation.encryption.*} (environment variables or mounted secrets).
 * It is validated on startup: without a Base64 key of exactly 32 bytes and a valid {@code keyId}, the service
 * does not start. A key is never generated automatically (the already stored events could not be decrypted),
 * nor is plain text used as a fallback.
 * <p>
 * Suitable for local development. In production it must be replaced by a secrets manager with access control,
 * auditing and rotation (see docs/company-outbox.md).
 */
@Component
public class ConfiguredInvitationEncryptionKeyProvider implements InvitationEncryptionKeyProvider {

    private static final Pattern KEY_ID = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    private final InvitationEncryptionKey activeKey;

    public ConfiguredInvitationEncryptionKeyProvider(InvitationEncryptionProperties properties) {
        String keyId = properties.keyId();
        if (keyId == null || !KEY_ID.matcher(keyId).matches()) {
            throw new IllegalStateException(
                "INVITATION_ENCRYPTION_KEY_ID must have between 1 and 64 characters [A-Za-z0-9._-]");
        }
        String encoded = properties.key();
        if (encoded == null || encoded.isBlank()) {
            throw new IllegalStateException("INVITATION_ENCRYPTION_KEY is not configured");
        }
        byte[] material;
        try {
            material = Base64.getDecoder().decode(encoded.strip());
        } catch (IllegalArgumentException exception) {
            // Without the value or the cause: they could contain part of the key.
            throw new IllegalStateException("INVITATION_ENCRYPTION_KEY is not valid Base64");
        }
        try {
            if (material.length != InvitationTokenCipher.KEY_BYTES) {
                throw new IllegalStateException("INVITATION_ENCRYPTION_KEY must decode to exactly 32 bytes");
            }
            this.activeKey = new InvitationEncryptionKey(keyId, new SecretKeySpec(material, "AES"));
        } finally {
            Arrays.fill(material, (byte) 0);
        }
    }

    @Override
    public InvitationEncryptionKey activeKey() {
        return activeKey;
    }

    @Override
    public Optional<InvitationEncryptionKey> findKey(String keyId) {
        return activeKey.keyId().equals(keyId) ? Optional.of(activeKey) : Optional.empty();
    }
}
