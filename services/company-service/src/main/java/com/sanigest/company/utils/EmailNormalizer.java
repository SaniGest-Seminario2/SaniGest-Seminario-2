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
 * Política de identidad de correo de SaniGest: los correos se comparan sin distinguir mayúsculas.
 * <p>
 * Normalizar = recortar espacios exteriores y pasar a minúsculas con {@link Locale#ROOT}, que es coherente
 * con Keycloak (almacena el correo en minúsculas) y, por tanto, con el correo que User Service recibe del
 * token. No se eliminan puntos ni sufijos "+" ni se aplican reglas propias de ningún proveedor.
 * El formato se valida con la misma restricción compartida {@link ValidEmail} que usan las demás entradas.
 */
public final class EmailNormalizer {

    /** Longitud máxima práctica de una dirección de correo (RFC 5321). */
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
     * Devuelve el correo normalizado.
     *
     * @throws ServiceException INVALID_ARGUMENT si está vacío, excede {@link #MAX_LENGTH} o no es válido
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
     * Forma canónica sin validar el formato: espacios exteriores recortados y minúsculas con {@link Locale#ROOT}.
     * Sirve para comparar con correos que ya vienen validados de otra fuente (por ejemplo, el correo
     * verificado del usuario autenticado).
     */
    public static String canonical(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}
