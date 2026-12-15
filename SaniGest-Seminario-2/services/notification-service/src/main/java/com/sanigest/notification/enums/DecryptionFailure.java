package com.sanigest.notification.enums;

/**
 * Motivo controlado por el que no se recuperó el token de una invitación. Valores acotados: aptos como etiqueta de
 * métricas y como futuro {@code last_error_code}.
 * <ul>
 *   <li>{@link #retryable()} {@code true}: incidencia operativa que puede corregirse sin tocar el evento (clave aún
 *       no provisionada, proveedor no disponible, configuración inválida). Queda para una futura política de
 *       recuperación; no implica reintentar de inmediato.</li>
 *   <li>{@code false}: el resultado no cambiará reintentando (material manipulado, contrato incompatible,
 *       invitación vencida o notificación no elegible). Nunca se intenta un descifrado alternativo.</li>
 * </ul>
 */
public enum DecryptionFailure {

    INVALID_PROTECTED_TOKEN(Category.CONTRACT, false),
    UNSUPPORTED_ENCRYPTION_ALGORITHM(Category.CONTRACT, false),
    INVALID_KEY_ID(Category.CONTRACT, false),
    INVALID_ENCRYPTION_CONTEXT(Category.CONTRACT, false),
    /** {@code protected_data} sin los datos necesarios para reconstruir el AAD (formato histórico o desconocido). */
    INCOMPATIBLE_PROTECTED_PAYLOAD(Category.CONTRACT, false),

    /** No hay clave autorizada con ese {@code keyId}: puede provisionarse más tarde. */
    DECRYPTION_KEY_NOT_FOUND(Category.KEY_MANAGEMENT, true),
    INVALID_DECRYPTION_KEY(Category.KEY_MANAGEMENT, true),
    /** Descifrado deshabilitado o configuración de claves inválida. */
    KEY_PROVIDER_UNAVAILABLE(Category.KEY_MANAGEMENT, true),
    CRYPTO_PROVIDER_FAILURE(Category.KEY_MANAGEMENT, true),

    INVALID_NONCE(Category.INTEGRITY, false),
    INVALID_CIPHERTEXT(Category.INTEGRITY, false),
    /** El tag GCM no verifica: material manipulado, clave distinta o AAD distinto. */
    INVALID_AUTHENTICATION_TAG(Category.INTEGRITY, false),
    /** Los metadatos de la notificación y los de su payload no describen la misma invitación. */
    PAYLOAD_INTEGRITY_CONFLICT(Category.INTEGRITY, false),
    /** El texto descifrado no tiene el formato del generador de Company Service. */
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
