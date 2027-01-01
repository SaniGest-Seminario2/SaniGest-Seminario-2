package com.sanigest.company.dtos.integration;

import java.util.UUID;

/** A member's name and email, read from User Service. Personal data: {@code toString()} only shows the ID. */
public record MemberProfile(UUID userId, String firstName, String lastName, String email) {

    @Override
    public String toString() {
        return "MemberProfile[userId=" + userId + "]";
    }
}
