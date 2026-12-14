package com.sanigest.company.security;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Genera tokens de invitación y calcula su hash.
 * <ul>
 *   <li>Token: 32 bytes de {@link SecureRandom} (256 bits de entropía) en Base64 URL-safe sin relleno:
 *       43 caracteres {@code [A-Za-z0-9_-]}, aptos para un enlace. No deriva de fechas, correos ni
 *       identificadores.</li>
 *   <li>Hash: SHA-256 en hexadecimal en minúsculas (64 caracteres). Con 256 bits de entropía no hace falta
 *       un algoritmo de hashing de contraseñas: la fuerza bruta sobre el hash es inviable.</li>
 * </ul>
 * Ningún mensaje de error incluye el token ni el hash.
 */
@Component
public class InvitationTokenGenerator {

    public static final int TOKEN_BYTES = 32;
    /** Longitud del token codificado: ceil(32 * 8 / 6) = 43 caracteres. */
    public static final int TOKEN_LENGTH = 43;
    public static final int HASH_LENGTH = 64;

    private static final Pattern TOKEN_FORMAT = Pattern.compile("[A-Za-z0-9_-]{" + TOKEN_LENGTH + "}");
    private static final Pattern HASH_FORMAT = Pattern.compile("[0-9a-f]{" + HASH_LENGTH + "}");
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final HexFormat HEX = HexFormat.of();

    private final SecureRandom secureRandom;

    public InvitationTokenGenerator() {
        this(new SecureRandom());
    }

    InvitationTokenGenerator(SecureRandom secureRandom) {
        this.secureRandom = Objects.requireNonNull(secureRandom, "secureRandom");
    }

    public GeneratedInvitationToken generate() {
        byte[] randomBytes = new byte[TOKEN_BYTES];
        secureRandom.nextBytes(randomBytes);
        String rawToken = ENCODER.encodeToString(randomBytes);
        return new GeneratedInvitationToken(rawToken, hash(rawToken));
    }

    /**
     * SHA-256 hexadecimal del token.
     *
     * @throws ServiceException INVALID_ARGUMENT si el token es nulo, vacío o no tiene el formato generado
     */
    public String hash(String rawToken) {
        if (!isWellFormedToken(rawToken)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "El token de invitación es inválido");
        }
        return HEX.formatHex(digest(rawToken));
    }

    /**
     * Compara en tiempo constante el hash de {@code rawToken} con {@code expectedHash}.
     * Un token mal formado nunca coincide.
     *
     * @throws IllegalArgumentException si {@code expectedHash} no es un hash válido (dato interno corrupto)
     */
    public boolean matches(String rawToken, String expectedHash) {
        if (!isValidHash(expectedHash)) {
            throw new IllegalArgumentException("El hash esperado no tiene el formato SHA-256 hexadecimal");
        }
        if (!isWellFormedToken(rawToken)) {
            return false;
        }
        return MessageDigest.isEqual(digest(rawToken), HEX.parseHex(expectedHash));
    }

    /** {@code true} si el valor es un SHA-256 hexadecimal en minúsculas de 64 caracteres. */
    public static boolean isValidHash(String value) {
        return value != null && HASH_FORMAT.matcher(value).matches();
    }

    /**
     * {@code true} si el valor tiene exactamente el formato generado (43 caracteres Base64 URL-safe sin relleno).
     * No transforma el valor: no recorta espacios ni cambia mayúsculas.
     */
    public static boolean isWellFormedToken(String rawToken) {
        return rawToken != null && TOKEN_FORMAT.matcher(rawToken).matches();
    }

    private static byte[] digest(String rawToken) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(rawToken.getBytes(StandardCharsets.US_ASCII));
        } catch (NoSuchAlgorithmException e) {
            // Todo JRE debe proveer SHA-256.
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
