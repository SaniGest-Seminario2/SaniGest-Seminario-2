package com.sanigest.contract.company.event;

import java.util.Objects;

/**
 * Invitation token encrypted with AES-256-GCM (see {@link InvitationTokenCipher}).
 *
 * @param algorithm  always {@value InvitationTokenCipher#ALGORITHM}
 * @param keyId      identifier of the key used; allows rotating keys
 * @param nonce      standard Base64 (RFC 4648 §4, padded) of the nonce's 12 bytes
 * @param ciphertext standard Base64 of the ciphertext followed by the 16-byte authentication tag
 */
public record EncryptedInvitationToken(String algorithm, String keyId, String nonce, String ciphertext) {

    public EncryptedInvitationToken {
        Objects.requireNonNull(algorithm, "algorithm");
        Objects.requireNonNull(keyId, "keyId");
        Objects.requireNonNull(nonce, "nonce");
        Objects.requireNonNull(ciphertext, "ciphertext");
    }

    /** Shows neither the nonce nor the ciphertext. */
    @Override
    public String toString() {
        return "EncryptedInvitationToken[algorithm=" + algorithm + ", keyId=" + keyId + ", nonce=<redacted>, ciphertext=<redacted>]";
    }
}
