package com.sanigest.notification.security;

import java.util.Arrays;
import java.util.Objects;
import java.util.function.Function;

/**
 * Decrypted invitation token, short-lived. For internal use only and with try-with-resources:
 * <pre>{@code
 * try (DecryptedInvitationToken token = resolver.resolveInvitationToken(notificationId, claimId)) {
 *     token.withToken(chars -> builder.append(chars));
 * }
 * }</pre>
 * <ul>
 *   <li>It keeps the token's ASCII bytes in a single array, received from the decryption without intermediate copies.
 *       {@link #close()} overwrites it with zeros; after that, any access fails.</li>
 *   <li>Access is controlled: {@link #withToken} hands over a read-only {@link CharSequence} view that stops
 *       working when the callback returns. The view creates no {@link String}s: its {@code toString()} returns
 *       {@code [REDACTED]} and {@code subSequence} is not supported. To compose a text use
 *       {@link StringBuilder#append(CharSequence)}, which copies character by character.</li>
 *   <li>{@link #toString()} does not show the token. It is not {@link java.io.Serializable}, is not a JPA entity, has
 *   no
 *       JavaBean getters (a JSON serializer finds no properties) and must not be returned over REST or gRPC.</li>
 *   <li>It is not thread-safe: it belongs to the thread that obtained it.</li>
 * </ul>
 * <b>Limitations:</b> overwriting the array reduces the exposure, but on the JVM it does not guarantee that no copies
 * remain. The cryptographic provider may use internal buffers; the garbage collector may have moved or copied the
 * array; a {@link String} the caller creates from the view is immutable and cannot be erased; a heap or process memory
 * dump taken while the token is alive contains it. The goal is to minimize the time and the number of copies, not to
 * promise an absolute erasure.
 */
public final class DecryptedInvitationToken implements AutoCloseable {

    private final byte[] value;
    private boolean closed;

    /** Takes ownership of {@code owned} (it does not copy it). Only {@link InvitationTokenDecryptionService} creates it. */
    DecryptedInvitationToken(byte[] owned) {
        this.value = Objects.requireNonNull(owned, "owned");
    }

    /**
     * Runs {@code action} with a read-only view of the token, valid only during the call.
     *
     * @throws IllegalStateException if it was already closed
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

    /** Length of the token in characters. */
    public int length() {
        requireOpen();
        return value.length;
    }

    public boolean closed() {
        return closed;
    }

    /** Overwrites the token with zeros. Idempotent. */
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

        /** It does not create substrings: they would be copies out of control. */
        @Override
        public CharSequence subSequence(int start, int end) {
            throw new UnsupportedOperationException("subSequence no está soportado para el token de invitación");
        }

        /** It does not return the token (it deliberately breaks CharSequence's contract to avoid leaks to logs). */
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
