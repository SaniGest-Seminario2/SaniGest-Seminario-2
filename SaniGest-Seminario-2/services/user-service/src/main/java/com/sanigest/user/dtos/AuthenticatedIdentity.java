package com.sanigest.user.dtos;

import java.time.Instant;

/**
 * Identity of the already validated access token (signature, issuer, audience and type). {@code issuedAt} is the
 * {@code iat} claim: it orders the profile's synchronizations so that an old token does not revert a more recent
 * change.
 */
public record AuthenticatedIdentity(
    String issuer,
    String subject,
    String firstName,
    String lastName,
    String email,
    boolean emailVerified,
    Instant issuedAt
) {

    /** Without {@code iat}: only for queries; provisioning rejects an identity without {@code iat}. */
    public AuthenticatedIdentity(String issuer, String subject, String firstName, String lastName, String email,
            boolean emailVerified) {
        this(issuer, subject, firstName, lastName, email, emailVerified, null);
    }

    /** Without name or email (personal data). */
    @Override
    public String toString() {
        return "AuthenticatedIdentity[issuer=" + issuer + ", emailVerified=" + emailVerified + ", issuedAt=" + issuedAt + "]";
    }
}
