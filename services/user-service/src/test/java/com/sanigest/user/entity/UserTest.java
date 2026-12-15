package com.sanigest.user.entity;

import com.sanigest.user.enums.UserStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("User Entity")
class UserTest {

    private static final String ISSUER =
        "http://localhost:8080/realms/sanigest";

    private static final String SUBJECT =
        "550e8400-e29b-41d4-a716-446655440000";

    private static final String FIRST_NAME = "Juan";
    private static final String LAST_NAME = "Perez";
    private static final String EMAIL = "juan@example.com";

    private User createUser(boolean emailVerified) {
        return new User(
            ISSUER,
            SUBJECT,
            FIRST_NAME,
            LAST_NAME,
            EMAIL,
            emailVerified
        );
    }

    @Nested
    @DisplayName("User creation")
    class UserCreationTests {

        @Test
        @DisplayName("Should create an active user when email is verified")
        void shouldCreateActiveUserWhenEmailIsVerified() {
            // Arrange
            boolean emailVerified = true;

            // Act
            User user = createUser(emailVerified);

            // Assert
            assertThat(user.getStatus())
                .isEqualTo(UserStatus.ACTIVE);

            assertThat(user.getEmailVerified())
                .isTrue();
        }

        @Test
        @DisplayName("Should create a pending user when email is not verified")
        void shouldCreatePendingUserWhenEmailIsNotVerified() {
            // Arrange
            boolean emailVerified = false;

            // Act
            User user = createUser(emailVerified);

            // Assert
            assertThat(user.getStatus())
                .isEqualTo(UserStatus.PENDING_VERIFICATION);

            assertThat(user.getEmailVerified())
                .isFalse();
        }

        @Test
        @DisplayName("Should preserve the supplied user profile")
        void shouldPreserveSuppliedUserProfile() {
            // Arrange & Act
            User user = createUser(true);

            // Assert
            assertThat(user.getFirstName())
                .isEqualTo(FIRST_NAME);

            assertThat(user.getLastName())
                .isEqualTo(LAST_NAME);

            assertThat(user.getEmail())
                .isEqualTo(EMAIL);
        }

        @Test
        @DisplayName("Should leave optional profile fields empty")
        void shouldLeaveOptionalProfileFieldsEmpty() {
            // Arrange & Act
            User user = createUser(true);

            // Assert
            assertThat(user.getPhone()).isNull();
            assertThat(user.getAvatarUrl()).isNull();
        }

        @Test
        @DisplayName("Should not assign an identifier before persistence")
        void shouldNotAssignIdentifierBeforePersistence() {
            // Arrange & Act
            User user = createUser(true);

            // Assert
            assertThat(user.getId()).isNull();
        }
    }

    @Nested
    @DisplayName("Persistence lifecycle")
    class PersistenceLifecycleTests {

        @Test
        @DisplayName("Should initialize timestamps before persistence")
        void shouldInitializeTimestampsBeforePersistence() {
            // Arrange
            User user = createUser(true);
            Instant before = Instant.now();

            // Act
            user.onCreate();

            Instant after = Instant.now();

            // Assert
            assertThat(user.getCreatedAt())
                .isNotNull()
                .isBetween(before, after);

            assertThat(user.getUpdatedAt())
                .isEqualTo(user.getCreatedAt());
        }

        @Test
        @DisplayName("Should leave timestamps empty before lifecycle callback")
        void shouldLeaveTimestampsEmptyBeforeLifecycleCallback() {
            // Arrange & Act
            User user = createUser(true);

            // Assert
            assertThat(user.getCreatedAt()).isNull();
            assertThat(user.getUpdatedAt()).isNull();
        }

        @Test
        @DisplayName("Should preserve creation timestamp when updated")
        void shouldPreserveCreationTimestampWhenUpdated() {
            // Arrange
            User user = createUser(true);
            user.onCreate();

            Instant originalCreatedAt = user.getCreatedAt();
            Instant beforeUpdate = Instant.now();

            // Act
            user.onUpdate();

            Instant afterUpdate = Instant.now();

            // Assert
            assertThat(user.getCreatedAt())
                .isEqualTo(originalCreatedAt);

            assertThat(user.getUpdatedAt())
                .isBetween(beforeUpdate, afterUpdate);

            assertThat(user.getUpdatedAt())
                .isAfterOrEqualTo(originalCreatedAt);
        }
    }
}
