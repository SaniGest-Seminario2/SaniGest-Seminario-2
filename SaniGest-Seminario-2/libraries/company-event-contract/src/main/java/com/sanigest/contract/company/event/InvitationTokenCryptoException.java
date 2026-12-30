package com.sanigest.contract.company.event;

import java.util.Objects;

/**
 * Failure when encrypting or decrypting an invitation token. The message never contains keys, tokens or encrypted
 * data.
 * <p>
 * {@link #reason()} classifies the failure with a bounded value (suitable for metrics and for deciding whether to
 * retry), without revealing which specific byte or field did not match.
 */
public class InvitationTokenCryptoException extends RuntimeException {

    /** Failure category. */
    public enum Reason {
        /** Unclassified (legacy constructors). */
        UNSPECIFIED,
        /** The declared algorithm is not {@value InvitationTokenCipher#ALGORITHM}. */
        UNSUPPORTED_ALGORITHM,
        /** Null key, for another algorithm or of a length other than 256 bits. */
        INVALID_KEY,
        /** Empty or invalid key identifier. */
        INVALID_KEY_ID,
        /** Nonce missing, not canonical Base64 or of a length other than 12 bytes. */
        INVALID_NONCE,
        /** Ciphertext missing, not canonical Base64, truncated (shorter than the tag) or too long. */
        INVALID_CIPHERTEXT,
        /** Cleartext token missing when encrypting. */
        INVALID_PLAINTEXT,
        /**
         * The authentication tag does not verify: tampered ciphertext or nonce, different key or different AAD.
         * GCM does not allow telling these causes apart, and it must not be attempted.
         */
        AUTHENTICATION_FAILED,
        /** The JDK's cryptographic provider failed (transformation unavailable or another platform error). */
        CRYPTO_PROVIDER_FAILURE
    }

    private final Reason reason;

    public InvitationTokenCryptoException(String message) {
        this(Reason.UNSPECIFIED, message);
    }

    public InvitationTokenCryptoException(String message, Throwable cause) {
        this(Reason.UNSPECIFIED, message, cause);
    }

    public InvitationTokenCryptoException(Reason reason, String message) {
        super(message);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public InvitationTokenCryptoException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = Objects.requireNonNull(reason, "reason");
    }

    public Reason reason() {
        return reason;
    }
}
