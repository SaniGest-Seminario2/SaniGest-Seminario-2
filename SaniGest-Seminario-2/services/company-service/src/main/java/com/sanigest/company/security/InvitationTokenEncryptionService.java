package com.sanigest.company.security;

import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.contract.company.event.InvitationTokenCryptoException;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.security.SecureRandom;
import java.util.Objects;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import com.sanigest.company.dtos.InvitationEncryptionKey;

/**
 * Encrypts the invitation token with the active key (AES-256-GCM, random nonce per operation and AAD
 * derived from the event's metadata). Company Service only encrypts: decrypting is up to the authorized
 * consumer, with {@link InvitationTokenCipher#decrypt}.
 * <p>
 * It logs neither inputs nor outputs. A failure throws {@link ServiceException} INTERNAL, which rolls
 * back the invitation's transaction; plain text is never used as a fallback.
 */
@Component
public class InvitationTokenEncryptionService {

    private final InvitationEncryptionKeyProvider keys;
    private final SecureRandom random;

    @Autowired
    public InvitationTokenEncryptionService(InvitationEncryptionKeyProvider keys) {
        this(keys, new SecureRandom());
    }

    InvitationTokenEncryptionService(InvitationEncryptionKeyProvider keys, SecureRandom random) {
        this.keys = Objects.requireNonNull(keys, "keys");
        this.random = Objects.requireNonNull(random, "random");
    }

    public EncryptedInvitationToken encrypt(String rawToken, InvitationEncryptionContext context) {
        try {
            InvitationEncryptionKey key = keys.activeKey();
            return InvitationTokenCipher.encrypt(key.keyId(), key.key(), rawToken, context, random);
        } catch (InvitationTokenCryptoException | IllegalStateException exception) {
            throw new ServiceException(ErrorCode.INTERNAL, "The invitation token could not be protected");
        }
    }
}
