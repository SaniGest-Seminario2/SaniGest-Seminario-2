package com.sanigest.notification.policy;

import com.sanigest.notification.enums.NotificationChannel;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.Validation;
import jakarta.validation.Validator;

import java.util.Locale;

import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

/**
 * Valida y normaliza el destinatario según el canal. Las reglas de correo solo se aplican a
 * {@link NotificationChannel#EMAIL}; un canal futuro definirá las suyas.
 * <p>
 * EMAIL sigue la política de identidad de correo de SaniGest (la misma que Company Service usa para las
 * invitaciones): espacios exteriores recortados, minúsculas con {@link Locale#ROOT} y formato validado con
 * la restricción compartida {@link ValidEmail}. Así la restricción de unicidad compara direcciones canónicas.
 */
public final class RecipientPolicy {

    /** Longitud máxima práctica de una dirección de correo (RFC 5321). */
    public static final int EMAIL_MAX_LENGTH = 254;

    private static final Validator VALIDATOR = Validation.byDefaultProvider()
        .configure()
        .messageInterpolator(new ParameterMessageInterpolator())
        .buildValidatorFactory()
        .getValidator();

    private record EmailCandidate(@ValidEmail String value) {}

    private RecipientPolicy() {}

    /** @throws IllegalArgumentException con un mensaje que no incluye el valor recibido */
    public static String normalize(NotificationChannel channel, String recipient) {
        if (recipient == null || recipient.isBlank()) {
            throw new IllegalArgumentException("recipient es obligatorio");
        }
        return switch (channel) {
            case EMAIL -> email(recipient);
        };
    }

    private static String email(String recipient) {
        String normalized = recipient.strip().toLowerCase(Locale.ROOT);
        if (normalized.length() > EMAIL_MAX_LENGTH) {
            throw new IllegalArgumentException("recipient excede " + EMAIL_MAX_LENGTH + " caracteres");
        }
        if (!VALIDATOR.validate(new EmailCandidate(normalized)).isEmpty()) {
            throw new IllegalArgumentException("recipient no es un correo electrónico válido");
        }
        return normalized;
    }
}
