package com.sanigest.user.dtos;

import java.util.UUID;

/** Datos mínimos para mostrar a un usuario en listados de otro servicio. Datos personales: no aparecen en logs. */
public record UserProfile(UUID id, String firstName, String lastName, String email) {

    @Override
    public String toString() {
        return "UserProfile[id=" + id + "]";
    }
}
