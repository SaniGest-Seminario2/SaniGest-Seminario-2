package com.sanigest.gateway.dtos.user;

import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.gateway.openapi.AllowedValues;

import java.time.Instant;

import org.jspecify.annotations.Nullable;

/** The authenticated user's profile. SENSITIVE: name, email and phone number. */
public record UserBody(
    String id,
    String firstName,
    String lastName,
    String email,
    @Nullable String phone,
    @Nullable String avatarUrl,
    boolean emailVerified,
    String locale,
    String timezone,
    @AllowedValues(of = UserStatus.class) String status,
    Instant createdAt,
    Instant updatedAt
) {}
