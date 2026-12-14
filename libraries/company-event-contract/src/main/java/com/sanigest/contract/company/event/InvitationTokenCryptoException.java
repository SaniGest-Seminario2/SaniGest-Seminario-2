package com.sanigest.contract.company.event;

import java.util.Objects;

/**
 * Fallo al cifrar o descifrar un token de invitación. El mensaje nunca contiene claves, tokens ni datos cifrados.
 * <p>
 * {@link #reason()} clasifica el fallo con un valor acotado (apto para métricas y para decidir si reintentar),
 * sin revelar qué byte o campo concreto no coincidió.
 */
public class InvitationTokenCryptoException extends RuntimeException {

    /** Categoría del fallo. */
    public enum Reason {
        /** Sin clasificar (constructores históricos). */
        UNSPECIFIED,
        /** El algoritmo declarado no es {@value InvitationTokenCipher#ALGORITHM}. */
        UNSUPPORTED_ALGORITHM,
        /** Clave nula, de otro algoritmo o de longitud distinta de 256 bits. */
        INVALID_KEY,
        /** Identificador de clave vacío o inválido. */
        INVALID_KEY_ID,
        /** Nonce ausente, no Base64 canónico o de longitud distinta de 12 bytes. */
        INVALID_NONCE,
        /** Texto cifrado ausente, no Base64 canónico, truncado (menor que el tag) o demasiado largo. */
        INVALID_CIPHERTEXT,
        /** Token en claro ausente al cifrar. */
        INVALID_PLAINTEXT,
        /**
         * El tag de autenticación no verifica: texto cifrado o nonce manipulados, clave distinta o AAD distinto.
         * GCM no permite distinguir entre estas causas, y no debe intentarse.
         */
        AUTHENTICATION_FAILED,
        /** El proveedor criptográfico del JDK falló (transformación no disponible u otro error de plataforma). */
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
