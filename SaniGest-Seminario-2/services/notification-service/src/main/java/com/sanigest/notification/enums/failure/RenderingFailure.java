package com.sanigest.notification.enums.failure;

/**
 * Controlled reason why a notification could not be prepared (rendered). Bounded values: suitable as a metrics
 * label ({@code errorCategory}) and as a future {@code last_error_code}.
 * <p>
 * None is retryable in itself: they describe data, templates or configuration that do not change by repeating.
 * The exception, {@link #INVITATION_DECRYPTION_FAILED}, inherits the decryption's classification
 * ({@link NotificationRenderingException#retryable()}), e.g. a key not provisioned yet.
 */
public enum RenderingFailure {

    NOTIFICATION_NOT_FOUND,
    UNSUPPORTED_NOTIFICATION_TYPE,
    UNSUPPORTED_NOTIFICATION_CHANNEL,
    /** Status that does not allow preparing the delivery (SENT, CANCELLED, FAILED, EXPIRED or someone else's lease). */
    NOTIFICATION_NOT_ELIGIBLE,
    /** {@code now >= expiresAt}. It is neither decrypted nor rendered. */
    NOTIFICATION_EXPIRED,
    INVALID_TEMPLATE_IDENTIFIER,
    TEMPLATE_VERSION_NOT_SUPPORTED,
    TEMPLATE_NOT_FOUND,
    /** Missing, extra or invalid variables; missing or inconsistent payload; non-invitable role. */
    INVALID_TEMPLATE_DATA,
    INVALID_FRONTEND_URL,
    INVALID_INVITATION_LINK,
    INVALID_EMAIL_SUBJECT,
    INVITATION_DECRYPTION_FAILED,
    TEMPLATE_RENDERING_FAILED
}
