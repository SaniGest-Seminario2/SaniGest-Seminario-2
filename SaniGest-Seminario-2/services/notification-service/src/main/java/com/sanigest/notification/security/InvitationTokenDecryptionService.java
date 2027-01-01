package com.sanigest.notification.security;

import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.EncryptedInvitationToken;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
import com.sanigest.contract.company.event.InvitationTokenCipher;
import com.sanigest.contract.company.event.InvitationTokenCryptoException;
import com.sanigest.contract.company.event.InvitationTokenFormat;
import com.sanigest.notification.enums.failure.DecryptionFailure;
import com.sanigest.notification.exceptions.InvitationDecryptionException;
import com.sanigest.notification.metrics.InvitationDecryptionMetrics;

import java.time.Duration;
import java.util.Arrays;
import java.util.Objects;

import javax.crypto.SecretKey;

import org.springframework.stereotype.Component;

/**
 * Recovers an invitation's original token from the material Company Service encrypted.
 * <p>
 * It uses exactly the shared contract ({@link InvitationTokenCipher}: AES-256-GCM, 12-byte nonce, 128-bit tag at the
 * end of the ciphertext, canonical standard Base64, canonical AAD v1 of {@link InvitationEncryptionContext}) and the
 * producer's token format validation ({@link InvitationTokenFormat}).
 * <ol>
 *   <li>Structure of the material: accepted algorithm (fixed list, the event does not choose it), nonce and
 *   ciphertext. It is
 *       checked before resolving the key so that broken material is not classified as a key failure.</li>
 *   <li>Context: it must be {@code company.invitation.created} v1.</li>
 *   <li>Key by {@code keyId} ({@link DecryptionKeyProvider}); without alternatives.</li>
 *   <li>AES-GCM with the rebuilt AAD. {@code doFinal} verifies the tag before returning data: with any
 *       tampering there is no partial result.</li>
 *   <li>Token format: 43 canonical URL-safe Base64 characters (32 bytes). It is not normalized.</li>
 * </ol>
 * It does not access a database, call other services, publish events, send emails or log anything: the logs are
 * emitted by the caller with technical identifiers. It does not check the token's hash: that belongs to Company
 * Service when the invitation is accepted.
 */
@Component
public class InvitationTokenDecryptionService {

    private final DecryptionKeyProvider keys;
    private final InvitationDecryptionMetrics metrics;

    public InvitationTokenDecryptionService(DecryptionKeyProvider keys, InvitationDecryptionMetrics metrics) {
        this.keys = Objects.requireNonNull(keys, "keys");
        this.metrics = Objects.requireNonNull(metrics, "metrics");
    }

    /**
     * @return the token, which the caller must close ({@link DecryptedInvitationToken#close()})
     * @throws InvitationDecryptionException with the corresponding {@link DecryptionFailure}
     */
    public DecryptedInvitationToken decrypt(EncryptedInvitationToken protectedToken, InvitationEncryptionContext context) {
        long start = System.nanoTime();
        try {
            DecryptedInvitationToken token = doDecrypt(protectedToken, context);
            metrics.recordSuccess(Duration.ofNanos(System.nanoTime() - start));
            return token;
        } catch (InvitationDecryptionException exception) {
            metrics.recordFailure(exception.failure(), Duration.ofNanos(System.nanoTime() - start));
            throw exception;
        }
    }

    private DecryptedInvitationToken doDecrypt(EncryptedInvitationToken protectedToken, InvitationEncryptionContext context) {
        if (protectedToken == null) {
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_PROTECTED_TOKEN);
        }
        if (context == null
            || !CompanyInvitationCreatedEvent.EVENT_TYPE.equals(context.eventType())
            || context.eventVersion() != CompanyInvitationCreatedEvent.EVENT_VERSION) {
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_ENCRYPTION_CONTEXT);
        }
        try {
            InvitationTokenCipher.requireWellFormed(protectedToken);
        } catch (InvitationTokenCryptoException exception) {
            throw new InvitationDecryptionException(map(exception.reason()));
        }

        SecretKey key = keys.resolveDecryptionKey(protectedToken.keyId());

        byte[] plaintext;
        try {
            plaintext = InvitationTokenCipher.decryptToBytes(key, protectedToken, context);
        } catch (InvitationTokenCryptoException exception) {
            throw new InvitationDecryptionException(map(exception.reason()));
        }
        if (!InvitationTokenFormat.isWellFormed(plaintext)) {
            Arrays.fill(plaintext, (byte) 0);
            throw new InvitationDecryptionException(DecryptionFailure.INVALID_DECRYPTED_TOKEN);
        }
        return new DecryptedInvitationToken(plaintext);
    }

    static DecryptionFailure map(InvitationTokenCryptoException.Reason reason) {
        return switch (reason) {
            case UNSUPPORTED_ALGORITHM -> DecryptionFailure.UNSUPPORTED_ENCRYPTION_ALGORITHM;
            case INVALID_KEY -> DecryptionFailure.INVALID_DECRYPTION_KEY;
            case INVALID_KEY_ID -> DecryptionFailure.INVALID_KEY_ID;
            case INVALID_NONCE -> DecryptionFailure.INVALID_NONCE;
            case INVALID_CIPHERTEXT -> DecryptionFailure.INVALID_CIPHERTEXT;
            case AUTHENTICATION_FAILED -> DecryptionFailure.INVALID_AUTHENTICATION_TAG;
            case CRYPTO_PROVIDER_FAILURE -> DecryptionFailure.CRYPTO_PROVIDER_FAILURE;
            case INVALID_PLAINTEXT, UNSPECIFIED -> DecryptionFailure.INVALID_PROTECTED_TOKEN;
        };
    }
}
