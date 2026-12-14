package com.sanigest.notification.security;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;

/**
 * Token de invitación descifrado, de vida corta. Uso exclusivamente interno y con try-with-resources:
 * <pre>{@code
 * try (DecryptedInvitationToken token = resolver.resolveInvitationToken(notificationId, claimId)) {
 *     token.withToken(chars -> builder.append(chars));
 * }
 * }</pre>
 * <ul>
 *   <li>Guarda los bytes ASCII del token en un único arreglo, recibido del descifrado sin copias intermedias.
 *       {@link #close()} lo sobrescribe con ceros; después, cualquier acceso falla.</li>
 *   <li>El acceso es controlado: {@link #withToken} entrega una vista {@link CharSequence} de solo lectura que deja
 *       de funcionar al volver del callback. La vista no crea {@link String}s: su {@code toString()} devuelve
 *       {@code [REDACTED]} y {@code subSequence} no está soportado. Para componer un texto se usa
 *       {@link StringBuilder#append(CharSequence)}, que copia carácter a carácter.</li>
 *   <li>{@link #toString()} no muestra el token. No es {@link java.io.Serializable}, no es entidad JPA, no tiene
 *       getters de JavaBean (un serializador JSON no encuentra propiedades) y no debe devolverse por REST ni gRPC.</li>
 *   <li>No es seguro entre hilos: pertenece al hilo que lo obtuvo.</li>
 * </ul>
 * <b>Limitaciones:</b> sobrescribir el arreglo reduce la exposición, pero en la JVM no garantiza que no queden
 * copias. El proveedor criptográfico puede usar buffers internos; el recolector de basura puede haber movido o
 * copiado el arreglo; un {@link String} que el llamador cree a partir de la vista es inmutable y no se puede borrar;
 * un volcado de heap o de memoria del proceso tomado mientras el token vive lo contiene. El objetivo es minimizar
 * el tiempo y el número de copias, no prometer un borrado absoluto.
 */
public final class DecryptedInvitationToken implements AutoCloseable {

    private final byte[] value;
    private boolean closed;

    /** Toma la propiedad de {@code owned} (no lo copia). Solo lo crea {@link InvitationTokenDecryptionService}. */
    DecryptedInvitationToken(byte[] owned) {
        this.value = Objects.requireNonNull(owned, "owned");
    }

    /**
     * Ejecuta {@code action} con una vista de solo lectura del token, válida solo durante la llamada.
     *
     * @throws IllegalStateException si ya se cerró
     */
    public <R> R withToken(Function<? super CharSequence, ? extends R> action) {
        Objects.requireNonNull(action, "action");
        requireOpen();
        var view = new View();
        try {
            return action.apply(view);
        } finally {
            view.valid = false;
        }
    }

    /** Longitud del token en caracteres. */
    public int length() {
        requireOpen();
        return value.length;
    }

    public boolean closed() {
        return closed;
    }

    /** Sobrescribe el token con ceros. Idempotente. */
    @Override
    public void close() {
        if (!closed) {
            Arrays.fill(value, (byte) 0);
            closed = true;
        }
    }

    @Override
    public String toString() {
        return "DecryptedInvitationToken[REDACTED]";
    }

    private void requireOpen() {
        if (closed) {
            throw new IllegalStateException("El token de invitación ya fue cerrado");
        }
    }

    private final class View implements CharSequence {

        private boolean valid = true;

        @Override
        public int length() {
            check();
            return value.length;
        }

        @Override
        public char charAt(int index) {
            check();
            return (char) value[Objects.checkIndex(index, value.length)];
        }

        /** No crea subcadenas: serían copias fuera de control. */
        @Override
        public CharSequence subSequence(int start, int end) {
            throw new UnsupportedOperationException("subSequence no está soportado para el token de invitación");
        }

        /** No devuelve el token (incumple a propósito el contrato de CharSequence para evitar fugas a logs). */
        @Override
        public String toString() {
            return "[REDACTED]";
        }

        private void check() {
            if (!valid || closed) {
                throw new IllegalStateException("La vista del token ya no es válida");
            }
        }
    }
}
