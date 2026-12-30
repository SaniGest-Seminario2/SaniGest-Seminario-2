package com.sanigest.user.mappers;

import com.sanigest.user.dtos.UserResponse;
import com.sanigest.user.entity.User;

public final class UserMapper {

    private UserMapper() {}

    public static UserResponse toResponse(User user) {
        return new UserResponse(
            user.getId(),
            user.getFirstName(),
            user.getLastName(),
            user.getEmail(),
            user.getPhone(),
            user.getAvatarUrl(),
            user.getEmailVerified(),
            user.getLocale(),
            user.getStatus(),
            user.getCreatedAt(),
            user.getUpdatedAt()
        );
    }
}