package com.sanigest.notification.enums.failure;

/**
 * Controlled reason why an invitation's token was not recovered. Bounded values: suitable as a metrics label and as
 * a future {@code last_error_code}.
 * <ul>
 *   <li>{@link #retryable()} {@code true}: operational incident that can be fixed without touching the event (key
 *   not
 *       provisioned yet, provider unavailable, invalid configuration). It is left for a future recovery
 *       policy; it does not imply retrying immediately.</li>
 *   <li>{@code false}: the result will not change by retrying (tampered material, incompatible contract,
 *       expired invitation or non-eligible notification). An alternative decryption is never attempted.</li>
 * </ul>
 */
public enum DecryptionFailure {

    INVALID_PROTECTED_TOKEN(Category.CONTRACT, false),
    UNSUPPORTED_ENCRYPTION_ALGORITHM(Category.CONTRACT, false),
    INVALID_KEY_ID(Category.CONTRACT, false),
    INVALID_ENCRYPTION_CONTEXT(Category.CONTRACT, false),
    /** {@code protected_data} without the data needed to rebuild the AAD (historical or unknown format). */
    INCOMPATIBLE_PROTECTED_PAYLOAD(Category.CONTRACT, false),

    /** There is no authorized key with that {@code keyId}: it can be provisioned later. */
    DECRYPTION_KEY_NOT_FOUND(Category.KEY_MANAGEMENT, true),
    INVALID_DECRYPTION_KEY(Category.KEY_MANAGEMENT, true),
    /** Decryption disabled or invalid key configuration. */
    KEY_PROVIDER_UNAVAILABLE(Category.KEY_MANAGEMENT, true),
    CRYPTO_PROVIDER_FAILURE(Category.KEY_MANAGEMENT, true),

    INVALID_NONCE(Category.INTEGRITY, false),
    INVALID_CIPHERTEXT(Category.INTEGRITY, false),
    /** The GCM tag does not verify: tampered material, different key or different AAD. */
    INVALID_AUTHENTICATION_TAG(Category.INTEGRITY, false),
    /** The notification's metadata and its payload's do not describe the same invitation. */
    PAYLOAD_INTEGRITY_CONFLICT(Category.INTEGRITY, false),
    /** The decrypted text does not have the format of Company Service's generator. */
    INVALID_DECRYPTED_TOKEN(Category.INTEGRITY, false),

    NOTIFICATION_NOT_FOUND(Category.ELIGIBILITY, false),
    NOTIFICATION_NOT_ELIGIBLE(Category.ELIGIBILITY, false),
    PROTECTED_DATA_MISSING(Category.ELIGIBILITY, false),
    INVITATION_EXPIRED(Category.ELIGIBILITY, false);

    public enum Category { CONTRACT, KEY_MANAGEMENT, INTEGRITY, ELIGIBILITY }

    private final Category category;
    private final boolean retryable;

    DecryptionFailure(Category category, boolean retryable) {
        this.category = category;
        this.retryable = retryable;
    }

    public Category category() { return category; }
    public boolean retryable() { return retryable; }
}
