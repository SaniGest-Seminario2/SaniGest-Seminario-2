package com.sanigest.notification.utils.builder;

import java.util.Arrays;
import java.util.Objects;

/**
 * Invitation link that contains the original token. For internal use only, short-lived and with try-with-resources; only
 * {@link InvitationLinkBuilder} creates it.
 * <ul>
 *   <li>It keeps the link in a single {@code char[]}; {@link #close()} overwrites it and after that any access fails.</li>
 *   <li>{@link #toString()} returns {@code SensitiveInvitationLink[REDACTED]}: it cannot leak through logs, error
 *       messages or accidental concatenations. It is not {@link java.io.Serializable}, is not a JPA entity and has no
 *       JavaBean
 *       getters; it must not be returned over REST/gRPC or logged.</li>
 *   <li>{@link #revealForRendering()} creates a {@link String} with the link for the template engine, which only works
 *       with text. That {@code String} (and the rendered HTML/text that contains it) is immutable and cannot be erased:
 *       it must go straight to the template and be discarded.</li>
 * </ul>
 * <b>Important:</b> the link must reach the recipient, so the rendered email necessarily contains the token. Closing this
 * object (or the {@code DecryptedInvitationToken}) does not remove those copies, and the email's content cannot be kept
 * secret from the SMTP provider or from the recipient's mailbox.
 */
public final class SensitiveInvitationLink implements AutoCloseable {

    private final char[] value;
    private boolean closed;

    /** Takes ownership of {@code owned} (it does not copy it). */
    SensitiveInvitationLink(char[] owned) {
        this.value = Objects.requireNonNull(owned, "owned");
    }

    /**
     * The link's text to pass to the template engine.
     *
     * @throws IllegalStateException if it was already closed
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

    /** Overwrites the link. Idempotent. */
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
            throw new IllegalStateException("The invitation link was already closed");
        }
    }
}
