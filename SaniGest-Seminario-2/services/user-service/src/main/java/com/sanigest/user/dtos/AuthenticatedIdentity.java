package com.sanigest.user.dtos;

import java.time.Instant;

/**
 * Identidad del access token ya validado (firma, emisor, audiencia y tipo). {@code issuedAt} es el claim {@code iat}:
 * ordena las sincronizaciones del perfil para que un token antiguo no revierta un cambio más reciente.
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

    /** Sin {@code iat}: solo para consultas; el aprovisionamiento rechaza una identidad sin {@code iat}. */
    public AuthenticatedIdentity(String issuer, String subject, String firstName, String lastName, String email,
            boolean emailVerified) {
        this(issuer, subject, firstName, lastName, email, emailVerified, null);
    }

    /** Sin nombre ni correo (datos personales). */
    @Override
    public String toString() {
        return "AuthenticatedIdentity[issuer=" + issuer + ", emailVerified=" + emailVerified + ", issuedAt=" + issuedAt + "]";
    }
}
