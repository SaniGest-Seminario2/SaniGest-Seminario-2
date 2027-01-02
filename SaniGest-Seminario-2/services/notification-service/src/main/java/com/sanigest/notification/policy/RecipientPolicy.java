package com.sanigest.notification.policy;

import com.sanigest.notification.enums.type.NotificationChannel;
import com.sanigest.validation.constraint.ValidEmail;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import java.util.Locale;

import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

/**
 * Validates and normalizes the recipient according to the channel. The email rules only apply to
 * {@link NotificationChannel#EMAIL}; a future channel will define its own.
 * <p>
 * EMAIL follows SaniGest's email identity policy (the same one Company Service uses for invitations): outer
 * spaces trimmed, lowercase with {@link Locale#ROOT} and format validated with the shared constraint
 * {@link ValidEmail}. That way the uniqueness constraint compares canonical addresses.
 */
public final class RecipientPolicy {

    /** Practical maximum length of an email address (RFC 5321). */
    public static final int EMAIL_MAX_LENGTH = 254;

    private static final Validator VALIDATOR = Validation.byDefaultProvider()
        .configure()
        .messageInterpolator(new ParameterMessageInterpolator())
        .buildValidatorFactory()
        .getValidator();

    private record EmailCandidate(@ValidEmail String value) {}

    private RecipientPolicy() {}

    /** @throws IllegalArgumentException with a message that does not include the received value */
    public static String normalize(NotificationChannel channel, String recipient) {
        if (recipient == null || recipient.isBlank()) {
            throw new IllegalArgumentException("recipient is required");
        }
        return switch (channel) {
            case EMAIL -> requireEmail(recipient);
        };
    }

    private static String requireEmail(String recipient) {
        String normalized = recipient.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > EMAIL_MAX_LENGTH) {
            throw new IllegalArgumentException("recipient excede " + EMAIL_MAX_LENGTH + " caracteres");
        }
        if (!VALIDATOR.validate(new EmailCandidate(normalized)).isEmpty()) {
            throw new IllegalArgumentException("recipient is not a valid email address");
        }
        return normalized;
    }
}
