package com.sanigest.notification.exceptions;

import java.util.Objects;
import com.sanigest.notification.enums.DecryptionFailure;

/**
 * No se pudo recuperar el token de una invitación. Uso interno: nunca se expone por HTTP ni gRPC.
 * <p>
 * El mensaje es fijo por {@link DecryptionFailure} y no incluye tokens, claves, nonces, texto cifrado, AAD ni
 * correos. No se encadena la causa criptográfica: no aporta diagnóstico y podría acabar en un log.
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
