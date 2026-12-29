package com.sanigest.user.dtos;

import com.sanigest.user.enums.UserStatus;

import java.time.Instant;
import java.util.UUID;

public record UserResponse(
    UUID id,
    String firstName,
    String lastName,
    String email,
    String phone,
    String avatarUrl,
    boolean emailVerified,
    String locale,
    UserStatus status,
    Instant createdAt,
    Instant updatedAt
) {}