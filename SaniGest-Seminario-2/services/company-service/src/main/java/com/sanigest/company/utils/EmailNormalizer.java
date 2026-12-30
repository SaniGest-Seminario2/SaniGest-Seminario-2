package com.sanigest.company.utils;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidEmail;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import java.util.Locale;

import org.hibernate.validator.messageinterpolation.ParameterMessageInterpolator;

/**
 * SaniGest's email identity policy: emails are compared ignoring case.
 * <p>
 * Normalizing = trimming outer spaces and converting to lowercase with {@link Locale#ROOT}, which is
 * consistent with Keycloak (it stores the email in lowercase) and, therefore, with the email User Service
 * gets from the token. Neither dots nor "+" suffixes are removed, nor are any provider's own rules
 * applied.
 * The format is validated with the same shared constraint {@link ValidEmail} that the other inputs use.
 */
public final class EmailNormalizer {

    /** Practical maximum length of an email address (RFC 5321). */
    public static final int MAX_LENGTH = 254;

    private static final Validator VALIDATOR;

    static {
        ValidatorFactory factory = Validation.byDefaultProvider()
            .configure()
            .messageInterpolator(new ParameterMessageInterpolator())
            .buildValidatorFactory();
        VALIDATOR = factory.getValidator();
    }

    private record Candidate(@ValidEmail String value) {}

    private EmailNormalizer() {}

    /**
     * Returns the normalized email.
     *
     * @throws ServiceException INVALID_ARGUMENT if it is empty, exceeds {@link #MAX_LENGTH} or is not
     * valid
     */
    public static String normalize(String email) {
        if (email == null || email.isBlank()) {
            throw invalid("El correo electrónico es obligatorio");
        }
        String normalized = canonical(email);
        if (normalized.length() > MAX_LENGTH) {
            throw invalid("El correo electrónico excede la longitud máxima permitida");
        }
        if (!VALIDATOR.validate(new Candidate(normalized)).isEmpty()) {
            throw invalid("Debe ser un correo electrónico válido");
        }
        return normalized;
    }

    /**
     * Canonical form without validating the format: outer spaces trimmed and lowercase with {@link Locale#ROOT}.
     * It is for comparing with emails that come already validated from another source (for example, the
     * authenticated user's verified email).
     */
    public static String canonical(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}
