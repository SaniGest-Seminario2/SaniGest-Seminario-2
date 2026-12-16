package com.sanigest.company.dtos;

/**
 * Fila del listado de miembros: la membresía (Company Service) más el perfil (User Service). {@code profile} es
 * nulo si User Service no respondió o el usuario ya no existe; el listado no falla por eso.
 */
public record MemberView(MembershipView membership, MemberProfile profile) {
}
