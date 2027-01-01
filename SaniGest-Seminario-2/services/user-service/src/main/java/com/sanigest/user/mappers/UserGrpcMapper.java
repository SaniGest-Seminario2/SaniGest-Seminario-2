package com.sanigest.user.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.user.v1.UserStatus;
import com.sanigest.contract.user.v1.GetUserProfilesResponse;
import com.sanigest.user.dtos.UserProfile;
import com.sanigest.user.dtos.UserResponse;

import java.time.Instant;
import java.util.List;

public final class UserGrpcMapper {

    private UserGrpcMapper() {}

    public static com.sanigest.contract.user.v1.UserResponse toProto(
        UserResponse user
    ) {
        var builder =
            com.sanigest.contract.user.v1.UserResponse.newBuilder()
                .setId(user.id().toString())
                .setFirstName(user.firstName())
                .setLastName(user.lastName())
                .setEmail(user.email())
                .setEmailVerified(user.emailVerified())
                .setStatus(toProtoStatus(user.status()));

        if (user.phone() != null) {
            builder.setPhone(user.phone());
        }

        if (user.locale() != null) {
            builder.setLocale(user.locale());
        }

        if (user.avatarUrl() != null) {
            builder.setAvatarUrl(user.avatarUrl());
        }

        if (user.createdAt() != null) {
            builder.setCreatedAt(toTimestamp(user.createdAt()));
        }

        if (user.updatedAt() != null) {
            builder.setUpdatedAt(toTimestamp(user.updatedAt()));
        }

        return builder.build();
    }

    public static GetUserProfilesResponse toProto(List<UserProfile> profiles) {
        var builder = GetUserProfilesResponse.newBuilder();
        for (UserProfile userProfile : profiles) {
            builder.addProfiles(com.sanigest.contract.user.v1.UserProfile.newBuilder()
                .setId(userProfile.id().toString()).setFirstName(userProfile.firstName())
                .setLastName(userProfile.lastName()).setEmail(userProfile.email()));
        }
        return builder.build();
    }

    private static UserStatus toProtoStatus(
        com.sanigest.user.enums.UserStatus status
    ) {
        if (status == null) {
            return UserStatus.USER_STATUS_UNSPECIFIED;
        }

        return switch (status) {
            case ACTIVE -> UserStatus.ACTIVE;
            case PENDING_VERIFICATION -> UserStatus.PENDING_VERIFICATION;
            case SUSPENDED -> UserStatus.SUSPENDED;
            case DEACTIVATED -> UserStatus.DEACTIVATED;
        };
    }

    private static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder()
            .setSeconds(instant.getEpochSecond())
            .setNanos(instant.getNano())
            .build();
    }
}