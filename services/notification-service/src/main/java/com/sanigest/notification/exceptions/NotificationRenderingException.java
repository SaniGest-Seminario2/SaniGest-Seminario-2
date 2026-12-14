package com.sanigest.notification.exceptions;

import com.sanigest.notification.enums.DecryptionFailure;

import java.util.Objects;
import com.sanigest.notification.enums.RenderingFailure;

/**
 * No se pudo preparar el contenido de una notificación. Uso interno: nunca se expone por HTTP ni gRPC.
 * <p>
 * El mensaje es fijo por {@link RenderingFailure}: no incluye tokens, enlaces, HTML, texto renderizado, correos ni
 * nombres de empresa. No se encadena la causa (excepciones de Thymeleaf, SpEL o Jackson pueden citar fragmentos del
 * contenido) y no se captura la traza de pila de los llamadores para no inflar logs.
 */
public class NotificationRenderingException extends RuntimeException {

    private final RenderingFailure failure;
    private final boolean retryable;
    private final DecryptionFailure decryptionFailure;

    public NotificationRenderingException(RenderingFailure failure) {
        this(failure, false, null);
    }

    public NotificationRenderingException(RenderingFailure failure, boolean retryable, DecryptionFailure decryptionFailure) {
        super("No se pudo preparar la notificación: " + Objects.requireNonNull(failure, "failure").name()
            + (decryptionFailure == null ? "" : " (" + decryptionFailure.name() + ")"), null, false, false);
        this.failure = failure;
        this.retryable = retryable;
        this.decryptionFailure = decryptionFailure;
    }

    public RenderingFailure failure() {
        return failure;
    }

    /** {@code true} solo si el motivo puede corregirse sin tocar la notificación (p. ej. clave no provisionada). */
    public boolean retryable() {
        return retryable;
    }

    /** Motivo del descifrado cuando {@link #failure()} es {@link RenderingFailure#INVITATION_DECRYPTION_FAILED}. */
    public DecryptionFailure decryptionFailure() {
        return decryptionFailure;
    }
}
