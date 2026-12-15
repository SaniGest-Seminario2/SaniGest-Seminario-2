package com.sanigest.user.services;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.user.config.UserJpaTestConfig;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.UserRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;


import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.*;

import com.sanigest.user.config.PostgreSqlTestConfig;

@DataJpaTest
@ContextConfiguration(classes = UserJpaTestConfig.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
                PostgreSqlTestConfig.class,
                UserProvisioningService.class,
                UserService.class
})
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DisplayName("User Provisioning Integration")
class UserProvisioningIntegrationTest {

        private static final String ISSUER = "http://localhost:8080/realms/sanigest";

        private static final String SECOND_ISSUER = "https://identity.example.com/realms/external";

        private static final String SUBJECT = "keycloak-user-001";

        private static final String FIRST_NAME = "Juan";
        private static final String LAST_NAME = "Perez";
        private static final String EMAIL = "juan@example.com";


        @Autowired
        private UserRepository repository;

        @Autowired
        private UserProvisioningService provisioningService;

        @Autowired
        private UserService userService;

        @Autowired
        private JdbcTemplate jdbcTemplate;

        @Autowired
        private PlatformTransactionManager transactionManager;

        @BeforeEach
        void cleanDatabase() {
                repository.deleteAllInBatch();
        }

        private AuthenticatedIdentity validIdentity() {
                return new AuthenticatedIdentity(
                                ISSUER,
                                SUBJECT,
                                FIRST_NAME,
                                LAST_NAME,
                                EMAIL,
                                true);
        }

        private AuthenticatedIdentity identity(
                        String issuer,
                        String subject,
                        String email) {
                return new AuthenticatedIdentity(
                                issuer,
                                subject,
                                FIRST_NAME,
                                LAST_NAME,
                                email,
                                true);
        }

        private User findPersistedUser() {
                return repository
                                .findByIdentityIssuerAndIdentitySubject(
                                                ISSUER,
                                                SUBJECT)
                                .orElseThrow();
        }

        private void assertServiceError(
                        Runnable operation,
                        ErrorCode expectedCode) {
                assertThatThrownBy(operation::run)
                                .isInstanceOfSatisfying(
                                                ServiceException.class,
                                                exception -> assertThat(exception.getCode())
                                                                .isEqualTo(expectedCode));
        }

        private void updateUserStatus(
                        UUID userId,
                        UserStatus status) {
                int updatedRows = jdbcTemplate.update(
                                """
                                                UPDATE users
                                                SET status = ?
                                                WHERE id = ?
                                                """,
                                status.name(),
                                userId);

                assertThat(updatedRows).isEqualTo(1);
        }

        @Test
        @DisplayName("Should provision and commit a new user")
        void shouldProvisionNewUser() {
                // Act
                User user = provisioningService.provision(
                                validIdentity());

                // Assert
                assertThat(user.getId()).isNotNull();
                assertThat(user.getStatus())
                                .isEqualTo(UserStatus.ACTIVE);

                assertThat(repository.count()).isEqualTo(1);

                User persisted = findPersistedUser();

                assertThat(persisted.getId())
                                .isEqualTo(user.getId());

                assertThat(persisted.getEmail())
                                .isEqualTo(EMAIL);

                assertThat(persisted.getFirstName())
                                .isEqualTo(FIRST_NAME);

                assertThat(persisted.getLastName())
                                .isEqualTo(LAST_NAME);

                assertThat(persisted.getEmailVerified())
                                .isTrue();

                assertThat(persisted.getCreatedAt())
                                .isNotNull();

                assertThat(persisted.getUpdatedAt())
                                .isNotNull();
        }

        @Test
        @DisplayName("Should reuse the same UUID during repeated provisioning")
        void shouldReuseSameUuid() {
                User first = provisioningService.provision(
                                validIdentity());

                for (int i = 0; i < 10; i++) {
                        User repeated = provisioningService.provision(
                                        validIdentity());

                        assertThat(repeated.getId())
                                        .isEqualTo(first.getId());
                }

                assertThat(repository.count()).isEqualTo(1);
        }

        @Test
        @DisplayName("Should preserve the original persisted profile")
        void shouldPreserveOriginalProfile() {
                User original = provisioningService.provision(
                                validIdentity());

                Instant originalCreatedAt = original.getCreatedAt();

                Instant originalUpdatedAt = original.getUpdatedAt();

                AuthenticatedIdentity changedIdentity = new AuthenticatedIdentity(
                                ISSUER,
                                SUBJECT,
                                "Changed first name",
                                "Changed last name",
                                "changed@example.com",
                                true);

                User repeated = provisioningService.provision(
                                changedIdentity);

                User persisted = findPersistedUser();

                assertThat(repeated.getId())
                                .isEqualTo(original.getId());

                assertThat(persisted.getFirstName())
                                .isEqualTo(FIRST_NAME);

                assertThat(persisted.getLastName())
                                .isEqualTo(LAST_NAME);

                assertThat(persisted.getEmail())
                                .isEqualTo(EMAIL);

                assertThat(persisted.getCreatedAt())
                                .isEqualTo(originalCreatedAt);

                assertThat(persisted.getUpdatedAt())
                                .isEqualTo(originalUpdatedAt);

                assertThat(repository.count()).isEqualTo(1);
        }

        @Test
        @DisplayName("Should reject provisioning with an unverified email")
        void shouldRejectUnverifiedEmail() {
                AuthenticatedIdentity unverified = new AuthenticatedIdentity(
                                ISSUER,
                                SUBJECT,
                                FIRST_NAME,
                                LAST_NAME,
                                EMAIL,
                                false);

                assertServiceError(
                                () -> provisioningService.provision(unverified),
                                ErrorCode.PERMISSION_DENIED);

                assertThat(repository.count()).isZero();
        }

        @Test
        @DisplayName("Should reject provisioning with an incomplete profile")
        void shouldRejectIncompleteProfile() {
                AuthenticatedIdentity incomplete = new AuthenticatedIdentity(
                                ISSUER,
                                SUBJECT,
                                null,
                                LAST_NAME,
                                EMAIL,
                                true);

                assertServiceError(
                                () -> provisioningService.provision(incomplete),
                                ErrorCode.INVALID_ARGUMENT);

                assertThat(repository.count()).isZero();
        }

        @Test
        @DisplayName("Should reject provisioning without an identity")
        void shouldRejectNullIdentity() {
                assertServiceError(
                                () -> provisioningService.provision(null),
                                ErrorCode.UNAUTHENTICATED);

                assertThat(repository.count()).isZero();
        }

        @ParameterizedTest
        @EnumSource(value = UserStatus.class, names = {
                        "PENDING_VERIFICATION",
                        "SUSPENDED",
                        "DEACTIVATED"
        })
        @DisplayName("Should reject provisioning of non-active users")
        void shouldRejectNonActiveUser(UserStatus status) {
                User original = provisioningService.provision(
                                validIdentity());

                updateUserStatus(original.getId(), status);

                assertServiceError(
                                () -> provisioningService.provision(
                                                validIdentity()),
                                ErrorCode.PERMISSION_DENIED);

                User persisted = findPersistedUser();

                assertThat(persisted.getId())
                                .isEqualTo(original.getId());

                assertThat(persisted.getStatus())
                                .isEqualTo(status);

                assertThat(repository.count()).isEqualTo(1);
        }

        @Test
        @DisplayName("Should distinguish identities from different issuers")
        void shouldDistinguishDifferentIssuers() {
                User first = provisioningService.provision(
                                validIdentity());

                User second = provisioningService.provision(
                                identity(
                                                SECOND_ISSUER,
                                                SUBJECT,
                                                "second@example.com"));

                assertThat(first.getId())
                                .isNotEqualTo(second.getId());

                assertThat(repository.count()).isEqualTo(2);
        }

        @Test
        @DisplayName("Should distinguish different subjects")
        void shouldDistinguishDifferentSubjects() {
                User first = provisioningService.provision(
                                validIdentity());

                User second = provisioningService.provision(
                                identity(
                                                ISSUER,
                                                "keycloak-user-002",
                                                "second@example.com"));

                assertThat(first.getId())
                                .isNotEqualTo(second.getId());

                assertThat(repository.count()).isEqualTo(2);
        }

        @Test
        @DisplayName("Should reject a conflicting email without corrupting the existing user")
        void shouldRejectConflictingEmail() {
                User original = provisioningService.provision(
                                validIdentity());

                AuthenticatedIdentity conflicting = identity(
                                ISSUER,
                                "different-subject",
                                EMAIL);

                assertServiceError(
                                () -> provisioningService.provision(conflicting),
                                ErrorCode.ALREADY_EXISTS);

                assertThat(repository.count()).isEqualTo(1);

                assertThat(findPersistedUser().getId())
                                .isEqualTo(original.getId());

                assertThat(
                                repository.findByIdentityIssuerAndIdentitySubject(
                                                ISSUER,
                                                "different-subject"))
                                .isEmpty();
        }

        @Test
        @DisplayName("Should rollback provisioning when the enclosing transaction fails")
        void shouldRollbackProvisioning() {
                TransactionTemplate transaction = new TransactionTemplate(transactionManager);

                assertThatThrownBy(
                                () -> transaction.executeWithoutResult(status -> {
                                        User user = provisioningService.provision(
                                                        validIdentity());

                                        assertThat(user.getId()).isNotNull();

                                        assertThat(repository.count()).isEqualTo(1);

                                        throw new IllegalStateException(
                                                        "Forced transaction rollback");
                                }))
                                .isInstanceOf(IllegalStateException.class)
                                .hasMessage("Forced transaction rollback");

                assertThat(repository.count()).isZero();

                assertThat(
                                repository.findByIdentityIssuerAndIdentitySubject(
                                                ISSUER,
                                                SUBJECT))
                                .isEmpty();
        }

        @Test
        @DisplayName("Should allow provisioning after a previous rollback")
        void shouldProvisionAfterRollback() {
                TransactionTemplate transaction = new TransactionTemplate(transactionManager);

                UUID rolledBackId = transaction.execute(status -> {
                        User user = provisioningService.provision(
                                        validIdentity());

                        status.setRollbackOnly();

                        return user.getId();
                });

                assertThat(repository.count()).isZero();

                User committed = provisioningService.provision(
                                validIdentity());

                assertThat(committed.getId())
                                .isNotNull()
                                .isNotEqualTo(rolledBackId);

                assertThat(repository.count()).isEqualTo(1);
        }

        @Test
        @DisplayName("Should bootstrap and retrieve the same current user")
        void shouldBootstrapAndRetrieveCurrentUser() {
                var bootstrapped = userService.bootstrap(
                                validIdentity());

                var current = userService.getCurrentUser(
                                validIdentity());

                assertThat(bootstrapped.id())
                                .isEqualTo(current.id());

                assertThat(current.email())
                                .isEqualTo(EMAIL);

                assertThat(current.status())
                                .isEqualTo(UserStatus.ACTIVE);

                assertThat(repository.count()).isEqualTo(1);
        }

        @Test
        @DisplayName("Should not implicitly provision during current user lookup")
        void shouldNotImplicitlyProvisionUser() {
                assertServiceError(
                                () -> userService.getCurrentUser(
                                                validIdentity()),
                                ErrorCode.NOT_FOUND);

                assertThat(repository.count()).isZero();
        }

        @RepeatedTest(50)
        @DisplayName("Should provision a single user under concurrent requests")
        void shouldProvisionSingleUserConcurrently()
                        throws Exception {

                int workers = 8;

                List<UUID> ids = executeConcurrently(
                                workers,
                                false);

                assertThat(ids).hasSize(workers);
                assertThat(ids).doesNotContainNull();

                Set<UUID> uniqueIds = new HashSet<>(ids);

                assertThat(uniqueIds).hasSize(1);

                assertThat(repository.count()).isEqualTo(1);

                User persisted = findPersistedUser();

                assertThat(uniqueIds)
                                .containsExactly(persisted.getId());

                assertThat(persisted.getStatus())
                                .isEqualTo(UserStatus.ACTIVE);
        }

        @Test
        @DisplayName("Should provision independent identities concurrently")
        void shouldProvisionIndependentUsersConcurrently()
                        throws Exception {

                int workers = 8;

                List<UUID> ids = executeConcurrently(
                                workers,
                                true);

                assertThat(ids).hasSize(workers);
                assertThat(ids).doesNotContainNull();

                assertThat(new HashSet<>(ids))
                                .hasSize(workers);

                assertThat(repository.count())
                                .isEqualTo(workers);
        }

        private List<UUID> executeConcurrently(
                        int workers,
                        boolean distinctIdentities) throws Exception {

                ExecutorService executor = Executors.newFixedThreadPool(workers);

                CountDownLatch ready = new CountDownLatch(workers);

                CountDownLatch start = new CountDownLatch(1);

                List<Future<UUID>> futures = new ArrayList<>();

                try {
                        for (int i = 0; i < workers; i++) {
                                final int index = i;

                                futures.add(executor.submit(() -> {

                                        ready.countDown();

                                        if (!start.await(
                                                        15,
                                                        TimeUnit.SECONDS)) {
                                                throw new IllegalStateException(
                                                                "Concurrent start timeout");
                                        }

                                        AuthenticatedIdentity identity = distinctIdentities
                                                        ? identity(
                                                                        ISSUER,
                                                                        "concurrent-user-" + index,
                                                                        "concurrent-" + index
                                                                                        + "@example.com")
                                                        : validIdentity();

                                        return provisioningService
                                                        .provision(identity)
                                                        .getId();
                                }));
                        }

                        assertThat(
                                        ready.await(15, TimeUnit.SECONDS))
                                        .as("All workers should be ready")
                                        .isTrue();

                        start.countDown();

                        List<UUID> ids = new ArrayList<>();

                        for (Future<UUID> future : futures) {
                                ids.add(
                                                future.get(
                                                                30,
                                                                TimeUnit.SECONDS));
                        }

                        return ids;

                } finally {
                        start.countDown();

                        executor.shutdownNow();

                        if (!executor.awaitTermination(
                                        10,
                                        TimeUnit.SECONDS)) {
                                throw new IllegalStateException(
                                                "Concurrent workers did not terminate");
                        }
                }
        }
}

