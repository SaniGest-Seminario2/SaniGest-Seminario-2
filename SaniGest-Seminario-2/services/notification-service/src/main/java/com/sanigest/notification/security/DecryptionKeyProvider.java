package com.sanigest.notification.security;

import javax.crypto.SecretKey;

/**
 * Resolves the key Company Service encrypted a token with, by its {@code keyId}. Decryption only: Notification
 * Service has no active encryption key and generates no tokens.
 * <p>
 * Contract of every implementation:
 * <ul>
 *   <li>It only returns keys explicitly authorized for that {@code keyId}. Never another key as an alternative,
 *       never a key generated on the fly, and it never tries several keys.</li>
 *   <li>The {@code keyId} is a validated opaque identifier; it is never interpreted as a path, URL or resource
 *       name.</li>
 *   <li>It makes no remote calls within a database transaction: a future KMS/Vault provider is
 *       invoked after closing the read transaction (see {@link NotificationSecretResolver}).</li>
 * </ul>
 * Current implementation: {@link ConfiguredDecryptionKeyProvider}. Future ones: AWS KMS (envelope encryption),
 * Secrets Manager or Vault, without changing the consumers.
 */
public interface DecryptionKeyProvider {

    /**
     * @throws InvitationDecryptionException INVALID_KEY_ID, DECRYPTION_KEY_NOT_FOUND or
     * KEY_PROVIDER_UNAVAILABLE
     */
    SecretKey resolveDecryptionKey(String keyId);
}
