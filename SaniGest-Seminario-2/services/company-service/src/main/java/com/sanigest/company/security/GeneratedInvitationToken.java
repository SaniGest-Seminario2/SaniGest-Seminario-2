package com.sanigest.company.security;

import java.util.Objects;

/**
 * Token de invitación recién generado: el secreto ({@code rawToken}) y su hash SHA-256 ({@code tokenHash}).
 * <p>
 * Solo {@code tokenHash} se persiste. {@code rawToken} vive en memoria el tiempo necesario para construir el
 * enlace de invitación y no puede reconstruirse a partir del hash.
 * <p>
 * Es una clase (no un record) a propósito: no es {@link java.io.Serializable}, no expone getters de
 * JavaBean ni componentes de record que un serializador JSON pueda recorrer, y {@link #toString()} no
 * revela ninguno de los dos valores. No es una entidad JPA.
 */
public final class GeneratedInvitationToken {

    private final String rawToken;
    private final String tokenHash;

    GeneratedInvitationToken(String rawToken, String tokenHash) {
        this.rawToken = Objects.requireNonNull(rawToken, "rawToken");
        this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash");
    }

    /** Secreto que viaja en el enlace de invitación. No registrar ni persistir. */
    public String rawToken() { return rawToken; }

    /** SHA-256 en hexadecimal (64 caracteres, minúsculas): único valor que se persiste. */
    public String tokenHash() { return tokenHash; }

    @Override
    public String toString() {
        return "GeneratedInvitationToken[rawToken=<redacted>, tokenHash=<redacted>]";
    }
}
