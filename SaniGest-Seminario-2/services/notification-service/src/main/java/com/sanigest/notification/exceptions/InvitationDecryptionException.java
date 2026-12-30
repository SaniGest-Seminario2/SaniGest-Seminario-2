package com.sanigest.notification.exceptions;

import java.util.Objects;
import com.sanigest.notification.enums.DecryptionFailure;

/**
 * An invitation's token could not be recovered. Internal use: it is never exposed over HTTP or gRPC.
 * <p>
 * The message is fixed per {@link DecryptionFailure} and does not include tokens, keys, nonces, ciphertext,
 * AAD or emails. The cryptographic cause is not chained: it adds no diagnosis and could end up in a log.
 */
public class InvitationDecryptionException extends RuntimeException {

    private final DecryptionFailure failure;

    public InvitationDecryptionException(DecryptionFailure failure) {
        super("No se pudo recuperar el token de invitación: " + Objects.requireNonNull(failure, "failure").name(),
            null, false, false);
        this.failure = failure;
    }

    public DecryptionFailure failure() {
        return failure;
    }

    public boolean retryable() {
        return failure.retryable();
    }
}
