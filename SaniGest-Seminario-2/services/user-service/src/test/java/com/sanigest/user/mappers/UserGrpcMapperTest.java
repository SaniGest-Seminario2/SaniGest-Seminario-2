package com.sanigest.user.mappers;

import com.google.protobuf.Timestamp;
import com.google.protobuf.InvalidProtocolBufferException;
import com.sanigest.user.dtos.UserResponse;
import com.sanigest.user.enums.UserStatus;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("User gRPC Mapper")
class UserGrpcMapperTest {

    private static final UUID USER_ID =
        UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    private static final String FIRST_NAME = "Juan";
    private static final String LAST_NAME = "Perez";
    private static final String EMAIL = "juan@example.com";
    private static final String PHONE = "8095550100";

    private static final String AVATAR_URL =
        "https://example.com/avatar.png";

    private static final Instant CREATED_AT =
        Instant.parse("2026-12-14T12:00:00.123456789Z");

    private static final Instant UPDATED_AT =
        Instant.parse("2026-12-14T13:00:00.987654321Z");

    private UserResponse createUserResponse(
        String phone,
        String avatarUrl,
        boolean emailVerified,
        UserStatus status,
        Instant createdAt,
        Instant updatedAt
    ) {
        return new UserResponse(
            USER_ID,
            FIRST_NAME,
            LAST_NAME,
            EMAIL,
            phone,
            avatarUrl,
            emailVerified,
            "en-US",
            status,
            createdAt,
            updatedAt
        );
    }

    private UserResponse validUserResponse() {
        return createUserResponse(
            PHONE,
            AVATAR_URL,
            true,
            UserStatus.ACTIVE,
            CREATED_AT,
            UPDATED_AT
        );
    }

    private void assertTimestamp(
        Timestamp timestamp,
        Instant expected
    ) {
        assertThat(timestamp.getSeconds())
            .isEqualTo(expected.getEpochSecond());

        assertThat(timestamp.getNanos())
            .isEqualTo(expected.getNano());
    }

    @Nested
    @DisplayName("Basic field mapping")
    class BasicFieldMappingTests {

        @Test
        @DisplayName("Should map a complete user response")
        void shouldMapCompleteUserResponse() {
            // Arrange
            UserResponse user = validUserResponse();

            // Act
            var response = UserGrpcMapper.toProto(user);

            // Assert
            assertThat(response).isNotNull();

            assertThat(response.getId())
                .isEqualTo(USER_ID.toString());

            assertThat(response.getFirstName())
                .isEqualTo(FIRST_NAME);

            assertThat(response.getLastName())
                .isEqualTo(LAST_NAME);

            assertThat(response.getEmail())
                .isEqualTo(EMAIL);

            assertThat(response.getPhone())
                .isEqualTo(PHONE);

            assertThat(response.getAvatarUrl())
                .isEqualTo(AVATAR_URL);

            assertThat(response.getEmailVerified())
                .isTrue();

            assertThat(response.getStatus())
                .isEqualTo(
                    com.sanigest.contract.user.v1.UserStatus.ACTIVE
                );

            assertThat(response.hasCreatedAt()).isTrue();
            assertThat(response.hasUpdatedAt()).isTrue();

            assertTimestamp(response.getCreatedAt(), CREATED_AT);
            assertTimestamp(response.getUpdatedAt(), UPDATED_AT);
        }

        @Test
        @DisplayName("Should preserve the internal UUID")
        void shouldPreserveInternalUuid() {
            // Act
            var response =
                UserGrpcMapper.toProto(validUserResponse());

            // Assert
            UUID mappedId = UUID.fromString(response.getId());

            assertThat(mappedId).isEqualTo(USER_ID);
        }

        @Test
        @DisplayName("Should preserve an unverified email")
        void shouldPreserveUnverifiedEmail() {
            // Arrange
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                false,
                UserStatus.PENDING_VERIFICATION,
                CREATED_AT,
                UPDATED_AT
            );

            // Act
            var response = UserGrpcMapper.toProto(user);

            // Assert
            assertThat(response.getEmailVerified()).isFalse();
        }
    }

    @Nested
    @DisplayName("Optional field mapping")
    class OptionalFieldMappingTests {

        @Test
        @DisplayName("Should map an existing phone")
        void shouldMapExistingPhone() {
            var response =
                UserGrpcMapper.toProto(validUserResponse());

            assertThat(response.hasPhone()).isTrue();

            assertThat(response.getPhone())
                .isEqualTo(PHONE);
        }

        @Test
        @DisplayName("Should omit a null phone")
        void shouldOmitNullPhone() {
            UserResponse user = createUserResponse(
                null,
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasPhone()).isFalse();
            assertThat(response.getPhone()).isEmpty();
        }

        @Test
        @DisplayName("Should preserve an explicitly empty phone")
        void shouldPreserveEmptyPhone() {
            UserResponse user = createUserResponse(
                "",
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasPhone()).isTrue();
            assertThat(response.getPhone()).isEmpty();
        }

        @Test
        @DisplayName("Should map an existing avatar URL")
        void shouldMapExistingAvatarUrl() {
            var response =
                UserGrpcMapper.toProto(validUserResponse());

            assertThat(response.hasAvatarUrl()).isTrue();

            assertThat(response.getAvatarUrl())
                .isEqualTo(AVATAR_URL);
        }

        @Test
        @DisplayName("Should omit a null avatar URL")
        void shouldOmitNullAvatarUrl() {
            UserResponse user = createUserResponse(
                PHONE,
                null,
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasAvatarUrl()).isFalse();
            assertThat(response.getAvatarUrl()).isEmpty();
        }

        @Test
        @DisplayName("Should preserve an explicitly empty avatar URL")
        void shouldPreserveEmptyAvatarUrl() {
            UserResponse user = createUserResponse(
                PHONE,
                "",
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasAvatarUrl()).isTrue();
            assertThat(response.getAvatarUrl()).isEmpty();
        }

        @Test
        @DisplayName("Should omit both optional profile fields")
        void shouldOmitBothOptionalFields() {
            UserResponse user = createUserResponse(
                null,
                null,
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasPhone()).isFalse();
            assertThat(response.hasAvatarUrl()).isFalse();
        }
    }

    @Nested
    @DisplayName("User status mapping")
    class UserStatusMappingTests {

        @ParameterizedTest
        @CsvSource({
            "ACTIVE, ACTIVE",
            "PENDING_VERIFICATION, PENDING_VERIFICATION",
            "SUSPENDED, SUSPENDED",
            "DEACTIVATED, DEACTIVATED"
        })
        @DisplayName("Should map domain status to protobuf status")
        void shouldMapUserStatus(
            UserStatus domainStatus,
            com.sanigest.contract.user.v1.UserStatus expectedStatus
        ) {
            // Arrange
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                domainStatus,
                CREATED_AT,
                UPDATED_AT
            );

            // Act
            var response = UserGrpcMapper.toProto(user);

            // Assert
            assertThat(response.getStatus())
                .isEqualTo(expectedStatus);
        }

        @Test
        @DisplayName("Should map null status to unspecified")
        void shouldMapNullStatusToUnspecified() {
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                null,
                CREATED_AT,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.getStatus())
                .isEqualTo(
                    com.sanigest.contract.user.v1.UserStatus
                        .USER_STATUS_UNSPECIFIED
                );

            assertThat(response.getStatusValue()).isZero();
        }
    }

    @Nested
    @DisplayName("Timestamp mapping")
    class TimestampMappingTests {

        @Test
        @DisplayName("Should map creation timestamp")
        void shouldMapCreatedAt() {
            var response =
                UserGrpcMapper.toProto(validUserResponse());

            assertThat(response.hasCreatedAt()).isTrue();

            assertTimestamp(
                response.getCreatedAt(),
                CREATED_AT
            );
        }

        @Test
        @DisplayName("Should map update timestamp")
        void shouldMapUpdatedAt() {
            var response =
                UserGrpcMapper.toProto(validUserResponse());

            assertThat(response.hasUpdatedAt()).isTrue();

            assertTimestamp(
                response.getUpdatedAt(),
                UPDATED_AT
            );
        }

        @Test
        @DisplayName("Should preserve nanosecond precision")
        void shouldPreserveNanosecondPrecision() {
            var response =
                UserGrpcMapper.toProto(validUserResponse());

            assertThat(response.getCreatedAt().getNanos())
                .isEqualTo(123456789);

            assertThat(response.getUpdatedAt().getNanos())
                .isEqualTo(987654321);
        }

        @Test
        @DisplayName("Should omit a null creation timestamp")
        void shouldOmitNullCreatedAt() {
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                null,
                UPDATED_AT
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasCreatedAt()).isFalse();
            assertThat(response.hasUpdatedAt()).isTrue();
        }

        @Test
        @DisplayName("Should omit a null update timestamp")
        void shouldOmitNullUpdatedAt() {
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                null
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasCreatedAt()).isTrue();
            assertThat(response.hasUpdatedAt()).isFalse();
        }

        @Test
        @DisplayName("Should omit both null timestamps")
        void shouldOmitBothNullTimestamps() {
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                null,
                null
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasCreatedAt()).isFalse();
            assertThat(response.hasUpdatedAt()).isFalse();
        }

        @Test
        @DisplayName("Should preserve the Unix epoch")
        void shouldPreserveUnixEpoch() {
            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                Instant.EPOCH,
                Instant.EPOCH
            );

            var response = UserGrpcMapper.toProto(user);

            assertThat(response.hasCreatedAt()).isTrue();
            assertThat(response.hasUpdatedAt()).isTrue();

            assertThat(response.getCreatedAt().getSeconds())
                .isZero();

            assertThat(response.getCreatedAt().getNanos())
                .isZero();
        }

        @Test
        @DisplayName("Should preserve timestamps before Unix epoch")
        void shouldPreserveTimestampBeforeUnixEpoch() {
            Instant instant =
                Instant.parse("1969-12-31T23:59:59.123456789Z");

            UserResponse user = createUserResponse(
                PHONE,
                AVATAR_URL,
                true,
                UserStatus.ACTIVE,
                instant,
                instant
            );

            var response = UserGrpcMapper.toProto(user);

            assertTimestamp(response.getCreatedAt(), instant);

            assertThat(response.getCreatedAt().getSeconds())
                .isEqualTo(-1);

            assertThat(response.getCreatedAt().getNanos())
                .isEqualTo(123456789);
        }
    }

    @Nested
    @DisplayName("Protobuf serialization")
    class ProtobufSerializationTests {

        @Test
        @DisplayName("Should preserve all fields after serialization")
        void shouldPreserveAllFieldsAfterSerialization()
            throws InvalidProtocolBufferException {

            // Arrange
            var original =
                UserGrpcMapper.toProto(validUserResponse());

            // Act
            byte[] serialized = original.toByteArray();

            var deserialized =
                com.sanigest.contract.user.v1.UserResponse
                    .parseFrom(serialized);

            // Assert
            assertThat(deserialized).isEqualTo(original);

            assertThat(deserialized.hasPhone()).isTrue();
            assertThat(deserialized.hasAvatarUrl()).isTrue();

            assertTimestamp(
                deserialized.getCreatedAt(),
                CREATED_AT
            );

            assertTimestamp(
                deserialized.getUpdatedAt(),
                UPDATED_AT
            );
        }

        @Test
        @DisplayName("Should preserve absent optional fields")
        void shouldPreserveAbsentOptionalFields()
            throws InvalidProtocolBufferException {

            // Arrange
            UserResponse user = createUserResponse(
                null,
                null,
                true,
                UserStatus.ACTIVE,
                null,
                null
            );

            var original = UserGrpcMapper.toProto(user);

            // Act
            var deserialized =
                com.sanigest.contract.user.v1.UserResponse
                    .parseFrom(original.toByteArray());

            // Assert
            assertThat(deserialized).isEqualTo(original);
            assertThat(deserialized.hasPhone()).isFalse();
            assertThat(deserialized.hasAvatarUrl()).isFalse();
            assertThat(deserialized.hasCreatedAt()).isFalse();
            assertThat(deserialized.hasUpdatedAt()).isFalse();
        }

        @Test
        @DisplayName("Should preserve explicitly empty optional fields")
        void shouldPreserveEmptyOptionalFields()
            throws InvalidProtocolBufferException {

            UserResponse user = createUserResponse(
                "",
                "",
                true,
                UserStatus.ACTIVE,
                CREATED_AT,
                UPDATED_AT
            );

            var original = UserGrpcMapper.toProto(user);

            var deserialized =
                com.sanigest.contract.user.v1.UserResponse
                    .parseFrom(original.toByteArray());

            assertThat(deserialized.hasPhone()).isTrue();
            assertThat(deserialized.getPhone()).isEmpty();

            assertThat(deserialized.hasAvatarUrl()).isTrue();
            assertThat(deserialized.getAvatarUrl()).isEmpty();
        }
    }
}
