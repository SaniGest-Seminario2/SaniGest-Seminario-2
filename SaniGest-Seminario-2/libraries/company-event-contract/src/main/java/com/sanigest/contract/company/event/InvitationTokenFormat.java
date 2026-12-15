package com.sanigest.contract.company.event;

import java.util.Arrays;
import java.util.Base64;

/**
 * Formato del token de invitación en claro, tal como lo genera Company Service ({@code InvitationTokenGenerator}):
 * {@value #TOKEN_BYTES} bytes aleatorios en Base64 URL-safe sin relleno, es decir, exactamente
 * {@value #TOKEN_LENGTH} caracteres {@code [A-Za-z0-9_-]} en forma canónica (los 2 bits sobrantes del último
 * carácter son cero).
 * <p>
 * El consumidor lo usa para comprobar que el token descifrado tiene la forma esperada. No normaliza nada: un
 * token que no cumple el formato se rechaza, nunca se corrige. Comprobar el formato no prueba que el token
 * corresponda a una invitación vigente; eso solo puede hacerlo Company Service contra su hash al aceptar.
 * <p>
 * Trabaja sobre los bytes ASCII del token para no crear {@link String} con el secreto.
 */
public final class InvitationTokenFormat {

    public static final int TOKEN_BYTES = 32;
    /** ceil(32 * 8 / 6) = 43 caracteres. */
    public static final int TOKEN_LENGTH = 43;

    private InvitationTokenFormat() {}

    /** {@code true} si {@code token} (bytes ASCII/UTF-8 del token) tiene exactamente el formato generado. */
    public static boolean isWellFormed(byte[] token) {
        if (token == null || token.length != TOKEN_LENGTH) {
            return false;
        }
        for (byte b : token) {
            if (!allowed(b)) {
                return false;
            }
        }
        byte[] decoded = null;
        byte[] reencoded = null;
        try {
            decoded = Base64.getUrlDecoder().decode(token);
            if (decoded.length != TOKEN_BYTES) {
                return false;
            }
            // Forma canónica: el decodificador del JDK ignora los bits sobrantes del último carácter.
            reencoded = Base64.getUrlEncoder().withoutPadding().encode(decoded);
            return Arrays.equals(reencoded, token);
        } catch (IllegalArgumentException e) {
            return false;
        } finally {
            if (decoded != null) Arrays.fill(decoded, (byte) 0);
            if (reencoded != null) Arrays.fill(reencoded, (byte) 0);
        }
    }

    /** Conveniencia para pruebas y para el productor; crea copias, no usar con secretos cuya vida se controla. */
    public static boolean isWellFormed(String token) {
        // Un carácter no ASCII se convierte en '?', que no está permitido.
        return token != null && isWellFormed(token.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private static boolean allowed(byte b) {
        return (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') || b == '-' || b == '_';
    }
}
