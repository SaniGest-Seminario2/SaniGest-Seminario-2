package com.sanigest.company.dtos;

import java.util.UUID;

/** Nombre y correo de un miembro, leídos de User Service. Datos personales: {@code toString()} solo muestra el ID. */
public record MemberProfile(UUID userId, String firstName, String lastName, String email) {

    @Override
    public String toString() {
        return "MemberProfile[userId=" + userId + "]";
    }
}
