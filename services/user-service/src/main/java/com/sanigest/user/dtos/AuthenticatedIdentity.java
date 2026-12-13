package com.sanigest.user.dtos;

public record AuthenticatedIdentity(
    String issuer,
    String subject,
    String firstName,
    String lastName,
    String email,
    boolean emailVerified
) {}