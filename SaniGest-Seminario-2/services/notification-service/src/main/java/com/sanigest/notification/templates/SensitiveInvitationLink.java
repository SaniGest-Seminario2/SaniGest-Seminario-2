package com.sanigest.notification.templates;

import java.util.Arrays;
import java.util.Objects;

/**
 * Enlace de invitación que contiene el token original. Uso exclusivamente interno, de vida corta y con
 * try-with-resources; solo lo crea {@link InvitationLinkBuilder}.
 * <ul>
 *   <li>Guarda el enlace en un único {@code char[]}; {@link #close()} lo sobrescribe y después cualquier acceso falla.</li>
 *   <li>{@link #toString()} devuelve {@code SensitiveInvitationLink[REDACTED]}: no puede filtrarse por logs, mensajes de
 *       error o concatenaciones accidentales. No es {@link java.io.Serializable}, no es entidad JPA y no tiene getters
 *       JavaBean; no debe devolverse por REST/gRPC ni registrarse.</li>
 *   <li>{@link #revealForRendering()} crea un {@link String} con el enlace para el motor de plantillas, que solo trabaja
 *       con texto. Ese {@code String} (y el HTML/texto renderizado que lo contiene) es inmutable y no puede borrarse:
 *       debe ir directo a la plantilla y descartarse.</li>
 * </ul>
 * <b>Importante:</b> el enlace debe llegar al destinatario, por lo que el correo renderizado contiene necesariamente el
 * token. Cerrar este objeto (o el {@code DecryptedInvitationToken}) no elimina esas copias, y el contenido del correo
 * no puede mantenerse secreto frente al proveedor SMTP ni al buzón del destinatario.
 */
public final class SensitiveInvitationLink implements AutoCloseable {

    private final char[] value;
    private boolean closed;

    /** Toma la propiedad de {@code owned} (no lo copia). */
    SensitiveInvitationLink(char[] owned) {
        this.value = Objects.requireNonNull(owned, "owned");
    }

    /**
     * Texto del enlace para pasarlo al motor de plantillas.
     *
     * @throws IllegalStateException si ya se cerró
     */
    public String revealForRendering() {
        requireOpen();
        return new String(value);
    }

    public int length() {
        requireOpen();
        return value.length;
    }

    public boolean closed() {
        return closed;
    }

    /** Sobrescribe el enlace. Idempotente. */
    @Override
    public void close() {
        if (!closed) {
            Arrays.fill(value, '\0');
            closed = true;
        }
    }

    @Override
    public String toString() {
        return "SensitiveInvitationLink[REDACTED]";
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("El enlace de invitación ya fue cerrado");
        }
    }
}
