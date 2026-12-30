package com.sanigest.company.security;

import java.util.Objects;

/**
 * Freshly generated invitation token: the secret ({@code rawToken}) and its SHA-256 hash
 * ({@code tokenHash}).
 * <p>
 * Only {@code tokenHash} is persisted. {@code rawToken} lives in memory for as long as needed to build the
 * invitation link and cannot be rebuilt from the hash.
 * <p>
 * It is a class (not a record) on purpose: it is not {@link java.io.Serializable}, it exposes no JavaBean
 * getters or record components that a JSON serializer could traverse, and {@link #toString()} reveals
 * neither of the two values. It is not a JPA entity.
 */
public final class GeneratedInvitationToken {

    private final String rawToken;
    private final String tokenHash;

    GeneratedInvitationToken(String rawToken, String tokenHash) {
        this.rawToken = Objects.requireNonNull(rawToken, "rawToken");
        this.tokenHash = Objects.requireNonNull(tokenHash, "tokenHash");
    }

    /** Secret that travels in the invitation link. Do not log or persist it. */
    public String rawToken() { return rawToken; }

    /** SHA-256 in hexadecimal (64 characters, lowercase): the only value that is persisted. */
    public String tokenHash() { return tokenHash; }

    @Override
    public String toString() {
        return "GeneratedInvitationToken[rawToken=<redacted>, tokenHash=<redacted>]";
    }
}
