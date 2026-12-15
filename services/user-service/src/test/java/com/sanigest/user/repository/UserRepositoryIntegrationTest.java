package com.sanigest.user.repository;

import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;

import jakarta.persistence.EntityManager;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.transaction.TestTransaction;


import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;

import com.sanigest.user.config.PostgreSqlTestConfig;
import com.sanigest.user.config.UserJpaTestConfig;
import org.springframework.test.context.ContextConfiguration;

@DataJpaTest
@ContextConfiguration(classes = UserJpaTestConfig.class)
@Import(PostgreSqlTestConfig.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@DisplayName("User Repository Integration")
class UserRepositoryIntegrationTest {

        private static final String ISSUER = "http://localhost:8080/realms/sanigest";

        private static final String SECOND_ISSUER = "https://identity.example.com/realms/external";

        private static final String SUBJECT = "keycloak-user-001";

        private static final String FIRST_NAME = "Juan";
        private static final String LAST_NAME = "Perez";
        private static final String EMAIL = "juan@example.com";

        @Autowired
        private UserRepository repository;

        @Autowired
        private EntityManager entityManager;

        private User createUser(
                        String issuer,
                        String subject,
                        String email,
                        boolean emailVerified) {
                return new User(
                                issuer,
                                subject,
                                FIRST_NAME,
                                LAST_NAME,
                                email,
                                emailVerified);
        }

        private User validUser() {
                return createUser(
                                ISSUER,
                                SUBJECT,
                                EMAIL,
                                true);
        }

        private User persistUser() {
                User user = repository.saveAndFlush(validUser());

                entityManager.clear();

                return user;
        }

        private int insertUser(
                        UUID id,
                        String issuer,
                        String subject,
                        String email) {
                return repository.insertIfAbsent(
                                id,
                                issuer,
                                subject,
                                FIRST_NAME,
                                LAST_NAME,
                                email,
                                java.time.Instant.parse("2026-01-01T12:00:00Z"));
        }

        @Nested
        @DisplayName("User persistence")
        class UserPersistenceTests {

                @Test
                @DisplayName("Should persist and retrieve a user")
                void shouldPersistAndRetrieveUser() {
                        // Arrange
                        User user = validUser();

                        // Act
                        User saved = repository.saveAndFlush(user);

                        entityManager.clear();

                        User retrieved = repository.findById(saved.getId())
                                        .orElseThrow();

                        // Assert
                        assertThat(retrieved.getId())
                                        .isEqualTo(saved.getId());

                        assertThat(retrieved.getFirstName())
                                        .isEqualTo(FIRST_NAME);

                        assertThat(retrieved.getLastName())
                                        .isEqualTo(LAST_NAME);

                        assertThat(retrieved.getEmail())
                                        .isEqualTo(EMAIL);

                        assertThat(retrieved.getEmailVerified())
                                        .isTrue();

                        assertThat(retrieved.getStatus())
                                        .isEqualTo(UserStatus.ACTIVE);
                }

                @Test
                @DisplayName("Should generate a UUID during persistence")
                void shouldGenerateUuidDuringPersistence() {
                        User user = validUser();

                        assertThat(user.getId()).isNull();

                        User saved = repository.saveAndFlush(user);

                        assertThat(saved.getId()).isNotNull();

                        entityManager.clear();

                        assertThat(repository.findById(saved.getId()))
                                        .isPresent();
                }

                @Test
                @DisplayName("Should persist nullable profile fields")
                void shouldPersistNullableProfileFields() {
                        User saved = persistUser();

                        User retrieved = repository.findById(saved.getId())
                                        .orElseThrow();

                        assertThat(retrieved.getPhone()).isNull();
                        assertThat(retrieved.getAvatarUrl()).isNull();
                }

                @ParameterizedTest
                @ValueSource(booleans = { true, false })
                @DisplayName("Should persist the appropriate initial status")
                void shouldPersistInitialStatus(boolean emailVerified) {
                        User user = createUser(
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL,
                                        emailVerified);

                        User saved = repository.saveAndFlush(user);

                        entityManager.clear();

                        User retrieved = repository.findById(saved.getId())
                                        .orElseThrow();

                        UserStatus expectedStatus = emailVerified
                                        ? UserStatus.ACTIVE
                                        : UserStatus.PENDING_VERIFICATION;

                        assertThat(retrieved.getStatus())
                                        .isEqualTo(expectedStatus);

                        assertThat(retrieved.getEmailVerified())
                                        .isEqualTo(emailVerified);
                }

                @Test
                @DisplayName("Should initialize persistence timestamps")
                void shouldInitializePersistenceTimestamps() {
                        Instant before = Instant.now().minusSeconds(1);

                        User saved = persistUser();

                        User retrieved = repository.findById(saved.getId())
                                        .orElseThrow();

                        Instant after = Instant.now().plusSeconds(1);

                        assertThat(retrieved.getCreatedAt())
                                        .isNotNull()
                                        .isBetween(before, after);

                        assertThat(retrieved.getUpdatedAt())
                                        .isEqualTo(retrieved.getCreatedAt());
                }
        }

        @Nested
        @DisplayName("Repository queries")
        class RepositoryQueryTests {

                @Test
                @DisplayName("Should find user by issuer and subject")
                void shouldFindUserByIdentity() {
                        User saved = persistUser();

                        var result = repository.findByIdentityIssuerAndIdentitySubject(
                                        ISSUER,
                                        SUBJECT);

                        assertThat(result).isPresent();

                        assertThat(result.orElseThrow().getId())
                                        .isEqualTo(saved.getId());
                }

                @Test
                @DisplayName("Should return empty for an unknown identity")
                void shouldReturnEmptyForUnknownIdentity() {
                        persistUser();

                        var result = repository.findByIdentityIssuerAndIdentitySubject(
                                        ISSUER,
                                        "unknown-subject");

                        assertThat(result).isEmpty();
                }

                @Test
                @DisplayName("Should identify an existing identity")
                void shouldIdentifyExistingIdentity() {
                        persistUser();

                        assertThat(
                                        repository.existsByIdentityIssuerAndIdentitySubject(
                                                        ISSUER,
                                                        SUBJECT))
                                        .isTrue();
                }

                @Test
                @DisplayName("Should identify a missing identity")
                void shouldIdentifyMissingIdentity() {
                        assertThat(
                                        repository.existsByIdentityIssuerAndIdentitySubject(
                                                        ISSUER,
                                                        "unknown-subject"))
                                        .isFalse();
                }

                @Test
                @DisplayName("Should distinguish subjects across issuers")
                void shouldDistinguishSubjectsAcrossIssuers() {
                        User first = repository.saveAndFlush(validUser());

                        User second = repository.saveAndFlush(
                                        createUser(
                                                        SECOND_ISSUER,
                                                        SUBJECT,
                                                        "second@example.com",
                                                        true));

                        entityManager.clear();

                        var firstResult = repository.findByIdentityIssuerAndIdentitySubject(
                                        ISSUER,
                                        SUBJECT).orElseThrow();

                        var secondResult = repository.findByIdentityIssuerAndIdentitySubject(
                                        SECOND_ISSUER,
                                        SUBJECT).orElseThrow();

                        assertThat(firstResult.getId())
                                        .isEqualTo(first.getId());

                        assertThat(secondResult.getId())
                                        .isEqualTo(second.getId());

                        assertThat(firstResult.getId())
                                        .isNotEqualTo(secondResult.getId());
                }

                @Test
                @DisplayName("Should distinguish subjects within the same issuer")
                void shouldDistinguishSubjectsWithinIssuer() {
                        User first = repository.saveAndFlush(validUser());

                        User second = repository.saveAndFlush(
                                        createUser(
                                                        ISSUER,
                                                        "keycloak-user-002",
                                                        "second@example.com",
                                                        true));

                        entityManager.clear();

                        assertThat(
                                        repository.findByIdentityIssuerAndIdentitySubject(
                                                        ISSUER,
                                                        SUBJECT).orElseThrow().getId())
                                        .isEqualTo(first.getId());

                        assertThat(
                                        repository.findByIdentityIssuerAndIdentitySubject(
                                                        ISSUER,
                                                        "keycloak-user-002").orElseThrow().getId())
                                        .isEqualTo(second.getId());

                        assertThat(first.getId())
                                        .isNotEqualTo(second.getId());
                }

                @Test
                @DisplayName("Should retrieve multiple existing users")
                void shouldRetrieveMultipleUsers() {
                        User first = repository.saveAndFlush(validUser());

                        User second = repository.saveAndFlush(
                                        createUser(
                                                        ISSUER,
                                                        "keycloak-user-002",
                                                        "second@example.com",
                                                        true));

                        entityManager.clear();

                        var results = repository.findAllById(
                                        List.of(
                                                        first.getId(),
                                                        second.getId(),
                                                        UUID.randomUUID()));

                        assertThat(results)
                                        .extracting(User::getId)
                                        .containsExactlyInAnyOrder(
                                                        first.getId(),
                                                        second.getId());
                }
        }

        @Nested
        @DisplayName("Database constraints")
        class DatabaseConstraintTests {

                @Test
                @DisplayName("Should reject duplicate external identities")
                void shouldRejectDuplicateExternalIdentity() {
                        persistUser();

                        User duplicate = createUser(
                                        ISSUER,
                                        SUBJECT,
                                        "different@example.com",
                                        true);

                        assertThatThrownBy(
                                        () -> repository.saveAndFlush(duplicate)).isInstanceOf(
                                                        DataIntegrityViolationException.class);
                }

                @Test
                @DisplayName("Should reject duplicate email addresses")
                void shouldRejectDuplicateEmail() {
                        persistUser();

                        User duplicate = createUser(
                                        ISSUER,
                                        "different-subject",
                                        EMAIL,
                                        true);

                        assertThatThrownBy(
                                        () -> repository.saveAndFlush(duplicate)).isInstanceOf(
                                                        DataIntegrityViolationException.class);
                }

                @Test
                @DisplayName("Should reject a missing identity issuer")
                void shouldRejectMissingIssuer() {
                        User invalid = createUser(
                                        null,
                                        SUBJECT,
                                        EMAIL,
                                        true);

                        assertThatThrownBy(
                                        () -> repository.saveAndFlush(invalid)).isInstanceOf(
                                                        DataIntegrityViolationException.class);
                }

                @Test
                @DisplayName("Should reject a missing identity subject")
                void shouldRejectMissingSubject() {
                        User invalid = createUser(
                                        ISSUER,
                                        null,
                                        EMAIL,
                                        true);

                        assertThatThrownBy(
                                        () -> repository.saveAndFlush(invalid)).isInstanceOf(
                                                        DataIntegrityViolationException.class);
                }

                @Test
                @DisplayName("Should reject a missing email")
                void shouldRejectMissingEmail() {
                        User invalid = createUser(
                                        ISSUER,
                                        SUBJECT,
                                        null,
                                        true);

                        assertThatThrownBy(
                                        () -> repository.saveAndFlush(invalid)).isInstanceOf(
                                                        DataIntegrityViolationException.class);
                }
        }

        @Nested
        @DisplayName("Native atomic insertion")
        class NativeInsertionTests {

                @Test
                @DisplayName("Should insert a new user with insertIfAbsent")
                void shouldInsertNewUser() {
                        UUID id = UUID.randomUUID();

                        int affectedRows = insertUser(
                                        id,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        entityManager.clear();

                        User saved = repository.findById(id)
                                        .orElseThrow();

                        assertThat(affectedRows).isEqualTo(1);
                        assertThat(saved.getId()).isEqualTo(id);
                        assertThat(saved.getEmail()).isEqualTo(EMAIL);
                        assertThat(saved.getEmailVerified()).isTrue();

                        assertThat(saved.getStatus())
                                        .isEqualTo(UserStatus.ACTIVE);

                        assertThat(saved.getCreatedAt()).isNotNull();
                        assertThat(saved.getUpdatedAt()).isNotNull();

                        assertThat(saved.getCreatedAt())
                                        .isEqualTo(saved.getUpdatedAt());
                }

                @Test
                @DisplayName("Should ignore a repeated external identity")
                void shouldIgnoreRepeatedIdentity() {
                        UUID firstId = UUID.randomUUID();
                        UUID secondId = UUID.randomUUID();

                        int firstResult = insertUser(
                                        firstId,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        int secondResult = insertUser(
                                        secondId,
                                        ISSUER,
                                        SUBJECT,
                                        "different@example.com");

                        entityManager.clear();

                        assertThat(firstResult).isEqualTo(1);
                        assertThat(secondResult).isZero();

                        assertThat(repository.findById(firstId))
                                        .isPresent();

                        assertThat(repository.findById(secondId))
                                        .isEmpty();
                }

                @Test
                @DisplayName("Should preserve the original UUID")
                void shouldPreserveOriginalUuid() {
                        UUID firstId = UUID.randomUUID();
                        UUID secondId = UUID.randomUUID();

                        insertUser(
                                        firstId,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        insertUser(
                                        secondId,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        entityManager.clear();

                        User saved = repository.findByIdentityIssuerAndIdentitySubject(
                                        ISSUER,
                                        SUBJECT).orElseThrow();

                        assertThat(saved.getId()).isEqualTo(firstId);
                        assertThat(saved.getId()).isNotEqualTo(secondId);
                }

                @Test
                @DisplayName("Should preserve the original user profile")
                void shouldPreserveOriginalProfile() {
                        UUID originalId = UUID.randomUUID();

                        insertUser(
                                        originalId,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        entityManager.clear();

                        User original = repository.findById(originalId)
                                        .orElseThrow();

                        Instant originalCreatedAt = original.getCreatedAt();
                        Instant originalUpdatedAt = original.getUpdatedAt();

                        int result = repository.insertIfAbsent(
                                        UUID.randomUUID(),
                                        ISSUER,
                                        SUBJECT,
                                        "Changed first name",
                                        "Changed last name",
                                        "changed@example.com",
                                        java.time.Instant.parse("2026-01-01T12:00:00Z"));

                        entityManager.clear();

                        User saved = repository.findById(originalId)
                                        .orElseThrow();

                        assertThat(result).isZero();

                        assertThat(saved.getFirstName())
                                        .isEqualTo(FIRST_NAME);

                        assertThat(saved.getLastName())
                                        .isEqualTo(LAST_NAME);

                        assertThat(saved.getEmail())
                                        .isEqualTo(EMAIL);

                        assertThat(saved.getCreatedAt())
                                        .isEqualTo(originalCreatedAt);

                        assertThat(saved.getUpdatedAt())
                                        .isEqualTo(originalUpdatedAt);
                }

                @Test
                @DisplayName("Should ignore insertion with a conflicting email")
                void shouldIgnoreConflictingEmail() {
                        UUID originalId = UUID.randomUUID();
                        UUID conflictingId = UUID.randomUUID();

                        int firstResult = insertUser(
                                        originalId,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        int secondResult = insertUser(
                                        conflictingId,
                                        ISSUER,
                                        "different-subject",
                                        EMAIL);

                        entityManager.clear();

                        assertThat(firstResult).isEqualTo(1);
                        assertThat(secondResult).isZero();

                        assertThat(repository.count()).isEqualTo(1);

                        assertThat(repository.findById(originalId))
                                        .isPresent();

                        assertThat(repository.findById(conflictingId))
                                        .isEmpty();

                        assertThat(repository.existsByEmail(EMAIL))
                                        .isTrue();
                }

                @Test
                @DisplayName("Should allow the same subject under different issuers")
                void shouldAllowDifferentIssuers() {
                        UUID firstId = UUID.randomUUID();
                        UUID secondId = UUID.randomUUID();

                        int firstResult = insertUser(
                                        firstId,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        int secondResult = insertUser(
                                        secondId,
                                        SECOND_ISSUER,
                                        SUBJECT,
                                        "second@example.com");

                        entityManager.clear();

                        assertThat(firstResult).isEqualTo(1);
                        assertThat(secondResult).isEqualTo(1);

                        assertThat(repository.findById(firstId))
                                        .isPresent();

                        assertThat(repository.findById(secondId))
                                        .isPresent();
                }
        }

        @Nested
        @DisplayName("Transaction behavior")
        class TransactionTests {

                @Test
                @DisplayName("Should rollback an inserted user")
                void shouldRollbackInsertedUser() {
                        UUID id = UUID.randomUUID();

                        insertUser(
                                        id,
                                        ISSUER,
                                        SUBJECT,
                                        EMAIL);

                        entityManager.clear();

                        assertThat(repository.findById(id))
                                        .isPresent();

                        TestTransaction.flagForRollback();
                        TestTransaction.end();

                        TestTransaction.start();

                        assertThat(repository.findById(id))
                                        .isEmpty();
                }
        }
}
