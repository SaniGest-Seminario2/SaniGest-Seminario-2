package com.sanigest.notification.enums;

/**
 * Motivo controlado por el que no se pudo preparar (renderizar) una notificación. Valores acotados: aptos como
 * etiqueta de métricas ({@code errorCategory}) y como futuro {@code last_error_code}.
 * <p>
 * Ninguno es reintentable por sí mismo: describen datos, plantillas o configuración que no cambian al repetir.
 * La excepción {@link #INVITATION_DECRYPTION_FAILED} hereda la clasificación del descifrado
 * ({@link NotificationRenderingException#retryable()}), p. ej. una clave aún no provisionada.
 */
public enum RenderingFailure {

    NOTIFICATION_NOT_FOUND,
    UNSUPPORTED_NOTIFICATION_TYPE,
    UNSUPPORTED_NOTIFICATION_CHANNEL,
    /** Estado que no permite preparar la entrega (SENT, CANCELLED, FAILED, EXPIRED o lease ajeno). */
    NOTIFICATION_NOT_ELIGIBLE,
    /** {@code now >= expiresAt}. No se descifra ni se renderiza. */
    NOTIFICATION_EXPIRED,
    INVALID_TEMPLATE_IDENTIFIER,
    TEMPLATE_VERSION_NOT_SUPPORTED,
    TEMPLATE_NOT_FOUND,
    /** Variables ausentes, sobrantes o inválidas; payload ausente o inconsistente; rol no invitable. */
    INVALID_TEMPLATE_DATA,
    INVALID_FRONTEND_URL,
    INVALID_INVITATION_LINK,
    INVALID_EMAIL_SUBJECT,
    INVITATION_DECRYPTION_FAILED,
    TEMPLATE_RENDERING_FAILED
}
