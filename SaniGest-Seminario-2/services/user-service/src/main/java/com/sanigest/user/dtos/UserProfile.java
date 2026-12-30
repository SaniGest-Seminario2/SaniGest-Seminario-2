package com.sanigest.user.dtos;

import java.util.UUID;

/** Minimal data to show a user in another service's lists. Personal data: it does not appear in logs. */
public record UserProfile(UUID id, String firstName, String lastName, String email) {

    @Override
    public String toString() {
        return "UserProfile[id=" + id + "]";
    }
}
