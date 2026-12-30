package com.sanigest.company.security;

import java.util.Optional;
import com.sanigest.company.dtos.InvitationEncryptionKey;

/**
 * Source of the invitation token encryption keys. The current implementation reads them from the
 * configuration ({@link ConfiguredInvitationEncryptionKeyProvider}); it can be replaced by AWS KMS,
 * Secrets Manager, Vault or another manager without changing the consumers.
 */
public interface InvitationEncryptionKeyProvider {

    /** Key with which new tokens are encrypted. */
    InvitationEncryptionKey activeKey();

    /** Key by identifier, including earlier keys kept during a rotation. */
    Optional<InvitationEncryptionKey> findKey(String keyId);
}
