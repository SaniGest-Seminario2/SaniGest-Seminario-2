package com.sanigest.user.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.user.config.ClockConfig;
import com.sanigest.user.config.PostgreSqlTestConfig;
import com.sanigest.user.config.UserJpaTestConfig;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.IdentityAuditEventRepository;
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

@DataJpaTest
@ContextConfiguration(classes = UserJpaTestConfig.class)
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import({
                PostgreSqlTestConfig.class,
                ClockConfig.class,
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

        private static final Instant ISSUED_AT = Instant.parse("2026-01-01T12:00:00Z");


        @Autowired
        private UserRepository repository;

        @Autowired
        private UserProvisioningService provisioningService;

        @Autowired
        private UserService userService;

        @Autowired
        private IdentityAuditEventRepository auditRepository;

        @Autowired
        private JdbcTemplate jdbcTemplate;

        @Autowired
        private PlatformTransactionManager transactionManager;

        @BeforeEach
        void cleanDatabase() {
                // Insert-only table: only the cleanup turns off its triggers.
                jdbcTemplate.execute("ALTER TABLE identity_audit_events DISABLE TRIGGER USER");
                auditRepository.deleteAllInBatch();
                jdbcTemplate.execute("ALTER TABLE identity_audit_events ENABLE TRIGGER USER");
                repository.deleteAllInBatch();
        }

        private AuthenticatedIdentity validIdentity() {
                return new AuthenticatedIdentity(
                                ISSUER,
                                SUBJECT,
                                FIRST_NAME,
                                LAST_NAME,
                                EMAIL,
                                true,
                                ISSUED_AT);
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
                                true,
                                ISSUED_AT);
        }

        @Test
        @DisplayName("Should update the phone, keep it after a Keycloak sync and allow removing it")
        void shouldUpdatePhone() {
                UUID id = provisioningService.provision(validIdentity()).getId();
                Instant before = findPersistedUser().getUpdatedAt();

                var updated = userService.updateCurrentUser(validIdentity(), " 809-555-0100 ", null);

                assertThat(updated.id()).isEqualTo(id);
                assertThat(updated.phone()).isEqualTo("809-555-0100");
                assertThat(updated.updatedAt()).isAfter(before);

                provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT, "Juana", LAST_NAME, EMAIL, true,
                                ISSUED_AT.plusSeconds(60)));
                assertThat(findPersistedUser().getFirstName()).isEqualTo("Juana");
                assertThat(findPersistedUser().getPhone()).isEqualTo("809-555-0100");

                assertThat(userService.updateCurrentUser(validIdentity(), "", null).phone()).isNull();
                assertThat(findPersistedUser().getPhone()).isNull();
        }

        @Test
        @DisplayName("Should update the locale without touching the phone, and the phone without touching the locale")
        void shouldUpdateLocale() {
                provisioningService.provision(validIdentity());
                assertThat(findPersistedUser().getLocale()).isNull();
                userService.updateCurrentUser(validIdentity(), "809-555-0100", null);

                assertThat(userService.updateCurrentUser(validIdentity(), null, "en-US").locale()).isEqualTo("en-US");
                assertThat(findPersistedUser().getPhone()).isEqualTo("809-555-0100");

                userService.updateCurrentUser(validIdentity(), "", null);
                assertThat(findPersistedUser().getLocale()).isEqualTo("en-US");

                assertThatThrownBy(() -> userService.updateCurrentUser(validIdentity(), null, "fr-FR"))
                                .isInstanceOfSatisfying(ServiceException.class,
                                                exception -> assertThat(exception.getCode())
                                                .isEqualTo(ErrorCode.INVALID_ARGUMENT));
                assertThat(findPersistedUser().getLocale()).isEqualTo("en-US");

                assertThat(userService.updateCurrentUser(validIdentity(), null, "").locale())
                                .as("back to the company's language").isNull();
                assertThat(findPersistedUser().getLocale()).isNull();
        }

        @Test
        @DisplayName("Should not change anyone else's language")
        void shouldUpdateOnlyTheirOwnLocale() {
                provisioningService.provision(validIdentity());
                var colleague = new AuthenticatedIdentity(ISSUER, "colleague", "Ana", LAST_NAME, "ana@example.com", true,
                                ISSUED_AT);
                provisioningService.provision(colleague);

                userService.updateCurrentUser(validIdentity(), null, "en-US");

                assertThat(userService.getCurrentUser(validIdentity()).locale()).isEqualTo("en-US");
                assertThat(userService.getCurrentUser(colleague).locale()).isNull();
        }

        @Test
        @DisplayName("Should reject invalid phones, unknown users and inactive accounts without changes")
        void shouldRejectInvalidPhoneUpdates() {
                assertPhoneRejected("809-555-0100", ErrorCode.NOT_FOUND);

                provisioningService.provision(validIdentity());
                assertPhoneRejected("555-0100", ErrorCode.INVALID_ARGUMENT);

                jdbcTemplate.update("UPDATE users SET status = 'SUSPENDED'");
                assertPhoneRejected("809-555-0100", ErrorCode.PERMISSION_DENIED);
                assertThat(findPersistedUser().getPhone()).isNull();
        }

        private void assertPhoneRejected(String phone, ErrorCode code) {
                assertThatThrownBy(() -> userService.updateCurrentUser(validIdentity(), phone, null))
                                .isInstanceOfSatisfying(ServiceException.class,
                                                exception -> assertThat(exception.getCode()).isEqualTo(code));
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

        // --- Identity synchronization (Keycloak is the source of truth of name, email and verification) ---

        private AuthenticatedIdentity changedIdentity(Instant issuedAt) {
                return new AuthenticatedIdentity(ISSUER, SUBJECT, "  Juana ", "Pérez Díaz", " Juana.Perez@Example.com ",
                                true, issuedAt);
        }

        private void setUserServiceFields(UUID userId) {
                assertThat(jdbcTemplate.update("UPDATE users SET phone = ?, avatar_url = ? WHERE id = ?",
                                "809-555-0101", "https://cdn.example.com/a.png", userId)).isEqualTo(1);
        }

        @Test
        @DisplayName("Should synchronize the fields managed by Keycloak")
        void shouldSynchronizeKeycloakManagedFields() {
                User original = provisioningService.provision(validIdentity());

                User synced = provisioningService.provision(changedIdentity(ISSUED_AT.plusSeconds(60)));

                User persisted = findPersistedUser();
                assertThat(synced.getId()).isEqualTo(original.getId());
                assertThat(persisted.getFirstName()).isEqualTo("Juana");
                assertThat(persisted.getLastName()).isEqualTo("Pérez Díaz");
                assertThat(persisted.getEmail()).isEqualTo("juana.perez@example.com");
                assertThat(persisted.getEmailVerified()).isTrue();
                assertThat(persisted.getIdentitySyncedAt()).isEqualTo(ISSUED_AT.plusSeconds(60));
                assertThat(auditRepository.findByUserIdOrderByOccurredAtAsc(original.getId()))
                                .extracting(identityAuditEvent -> identityAuditEvent.getAction().name(),
                                    identityAuditEvent -> identityAuditEvent.getChangedFields())
                                .containsExactly(tuple("USER_PROVISIONED", null),
                                                tuple("EMAIL_CHANGED", "firstName,lastName,email"));
        }

        @Test
        @DisplayName("Should preserve the fields managed by User Service")
        void shouldPreserveUserServiceManagedFields() {
                User original = provisioningService.provision(validIdentity());
                setUserServiceFields(original.getId());

                provisioningService.provision(changedIdentity(ISSUED_AT.plusSeconds(60)));

                User persisted = findPersistedUser();
                assertThat(persisted.getPhone()).isEqualTo("809-555-0101");
                assertThat(persisted.getAvatarUrl()).isEqualTo("https://cdn.example.com/a.png");
                assertThat(persisted.getStatus()).isEqualTo(UserStatus.ACTIVE);
        }

        @Test
        @DisplayName("Should preserve the internal user id across synchronizations")
        void shouldPreserveInternalUserId() {
                User original = provisioningService.provision(validIdentity());

                for (int i = 1; i <= 3; i++) {
                        User synced = provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT,
                                        "Nombre" + i, LAST_NAME, "juan" + i + "@example.com", true,
                                        ISSUED_AT.plusSeconds(i * 60L)));
                        assertThat(synced.getId()).isEqualTo(original.getId());
                }
                assertThat(repository.count()).isEqualTo(1);
                assertThat(findPersistedUser().getEmail()).isEqualTo("juan3@example.com");
        }

        @Test
        @DisplayName("Should preserve the identity issuer and subject")
        void shouldPreserveIdentityIssuerAndSubject() {
                provisioningService.provision(validIdentity());

                provisioningService.provision(changedIdentity(ISSUED_AT.plusSeconds(60)));

                User persisted = findPersistedUser();
                assertThat(persisted.getIdentityIssuer()).isEqualTo(ISSUER);
                assertThat(persisted.getIdentitySubject()).isEqualTo(SUBJECT);
        }

        @Test
        @DisplayName("Should preserve createdAt and advance updatedAt on a real change")
        void shouldPreserveCreatedAt() {
                User original = provisioningService.provision(validIdentity());
                Instant createdAt = findPersistedUser().getCreatedAt();
                Instant updatedAt = findPersistedUser().getUpdatedAt();

                provisioningService.provision(changedIdentity(ISSUED_AT.plusSeconds(60)));

                User persisted = findPersistedUser();
                assertThat(persisted.getId()).isEqualTo(original.getId());
                assertThat(persisted.getCreatedAt()).isEqualTo(createdAt);
                assertThat(persisted.getUpdatedAt()).isAfterOrEqualTo(updatedAt);
        }

        @Test
        @DisplayName("Should not touch updatedAt when the profile is unchanged")
        void shouldNotUpdateTimestampWhenProfileIsUnchanged() {
                User original = provisioningService.provision(validIdentity());
                Instant updatedAt = findPersistedUser().getUpdatedAt();

                // Later token with the same data (and the email in another format): it is not an effective change.
                provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT, FIRST_NAME, LAST_NAME,
                                " JUAN@example.com", true, ISSUED_AT.plusSeconds(60)));

                User persisted = findPersistedUser();
                assertThat(persisted.getUpdatedAt()).isEqualTo(updatedAt);
                assertThat(persisted.getIdentitySyncedAt()).isEqualTo(ISSUED_AT);
                assertThat(auditRepository.findByUserIdOrderByOccurredAtAsc(original.getId())).hasSize(1);
        }

        @Test
        @DisplayName("Should reject an email that belongs to another identity without modifying either account")
        void shouldRejectConflictingEmailChange() {
                User first = provisioningService.provision(validIdentity());
                User other = provisioningService.provision(new AuthenticatedIdentity(ISSUER, "keycloak-user-002",
                                "Ana", "Gomez", "ana@example.com", true, ISSUED_AT));

                assertServiceError(() -> provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT,
                                "Juan Carlos", LAST_NAME, "ANA@example.com", true, ISSUED_AT.plusSeconds(60))),
                                ErrorCode.ALREADY_EXISTS);

                User persisted = findPersistedUser();
                assertThat(persisted.getId()).isEqualTo(first.getId());
                assertThat(persisted.getEmail()).isEqualTo(EMAIL);
                // Without a partial modification: the same token's name change was not applied either.
                assertThat(persisted.getFirstName()).isEqualTo(FIRST_NAME);
                assertThat(persisted.getIdentitySyncedAt()).isEqualTo(ISSUED_AT);
                assertThat(repository.findById(other.getId()).orElseThrow().getEmail()).isEqualTo("ana@example.com");
                assertThat(auditRepository.findByUserIdOrderByOccurredAtAsc(first.getId())).hasSize(1);
        }

        @Test
        @DisplayName("Should reject a new email that is not verified yet")
        void shouldRejectUnverifiedEmailChange() {
                provisioningService.provision(validIdentity());

                assertServiceError(() -> provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT,
                                FIRST_NAME, LAST_NAME, "nuevo@example.com", false, ISSUED_AT.plusSeconds(60))),
                                ErrorCode.PERMISSION_DENIED);

                User persisted = findPersistedUser();
                assertThat(persisted.getEmail()).isEqualTo(EMAIL);
                assertThat(persisted.getEmailVerified()).isTrue();
        }

        @ParameterizedTest
        @EnumSource(value = UserStatus.class, names = { "SUSPENDED", "DEACTIVATED" })
        @DisplayName("Should neither reactivate nor synchronize a suspended or deactivated user")
        void shouldPreserveSuspendedUserStatus(UserStatus status) {
                User original = provisioningService.provision(validIdentity());
                updateUserStatus(original.getId(), status);

                assertServiceError(() -> provisioningService.provision(changedIdentity(ISSUED_AT.plusSeconds(60))),
                                ErrorCode.PERMISSION_DENIED);

                User persisted = findPersistedUser();
                assertThat(persisted.getStatus()).isEqualTo(status);
                assertThat(persisted.getEmail()).isEqualTo(EMAIL);
                assertThat(persisted.getFirstName()).isEqualTo(FIRST_NAME);
                assertThat(persisted.getIdentitySyncedAt()).isEqualTo(ISSUED_AT);
        }

        @Test
        @DisplayName("Should ignore stale tokens so that an old JWT never reverts a synchronized change")
        void shouldRejectStaleIdentityUpdates() {
                User original = provisioningService.provision(validIdentity());
                provisioningService.provision(changedIdentity(ISSUED_AT.plusSeconds(120)));

                // Old token (earlier iat) and token from the same second with the previous data.
                User stale = provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT, FIRST_NAME,
                                LAST_NAME, EMAIL, true, ISSUED_AT.plusSeconds(60)));
                provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT, FIRST_NAME, LAST_NAME, EMAIL,
                                true, ISSUED_AT.plusSeconds(120)));

                User persisted = findPersistedUser();
                assertThat(stale.getId()).isEqualTo(original.getId());
                assertThat(persisted.getEmail()).isEqualTo("juana.perez@example.com");
                assertThat(persisted.getFirstName()).isEqualTo("Juana");
                assertThat(persisted.getIdentitySyncedAt()).isEqualTo(ISSUED_AT.plusSeconds(120));
        }

        @Test
        @DisplayName("Should reject a token without iat because it cannot be ordered")
        void shouldRejectIdentityWithoutIssuedAt() {
                assertServiceError(() -> provisioningService.provision(new AuthenticatedIdentity(ISSUER, SUBJECT,
                                FIRST_NAME, LAST_NAME, EMAIL, true)), ErrorCode.UNAUTHENTICATED);
                assertThat(repository.count()).isZero();
        }

        @RepeatedTest(10)
        @DisplayName("Should apply only the newest token under concurrent synchronizations")
        void shouldApplyNewestTokenUnderConcurrentSync() throws Exception {
                User original = provisioningService.provision(validIdentity());
                int workers = 8;

                List<Object> results = runConcurrently(workers, index -> provisioningService.provision(
                                new AuthenticatedIdentity(ISSUER, SUBJECT, "Nombre" + index, LAST_NAME,
                                                "juan" + index + "@example.com", true,
                                                ISSUED_AT.plusSeconds(10L * (index + 1))))
                                .getId());

                assertThat(results).containsOnly(original.getId());
                User persisted = findPersistedUser();
                int newest = workers - 1;
                assertThat(persisted.getFirstName()).isEqualTo("Nombre" + newest);
                assertThat(persisted.getEmail()).isEqualTo("juan" + newest + "@example.com");
                assertThat(persisted.getIdentitySyncedAt()).isEqualTo(ISSUED_AT.plusSeconds(10L * workers));
        }

        @RepeatedTest(10)
        @DisplayName("Should let exactly one account take an email under concurrent email changes")
        void shouldResolveConcurrentEmailCollision() throws Exception {
                int workers = 4;
                for (int i = 0; i < workers; i++) {
                        provisioningService.provision(new AuthenticatedIdentity(ISSUER, "subject-" + i, "Nombre",
                                        "Apellido", "user" + i + "@example.com", true, ISSUED_AT));
                }

                List<Object> results = runConcurrently(workers, index -> {
                        try {
                                return provisioningService.provision(new AuthenticatedIdentity(ISSUER,
                                    "subject-" + index,
                                                "Nombre", "Apellido", "shared@example.com", true,
                                                ISSUED_AT.plusSeconds(60))).getId();
                        } catch (ServiceException exception) {
                                return exception.getCode();
                        }
                });

                assertThat(results).filteredOn(UUID.class::isInstance).hasSize(1);
                assertThat(results).filteredOn(result -> result == ErrorCode.ALREADY_EXISTS).hasSize(workers - 1);
                assertThat(jdbcTemplate.queryForObject("SELECT count(*) FROM users WHERE email = 'shared@example.com'",
                                Integer.class)).isEqualTo(1);
                assertThat(repository.count()).isEqualTo(workers);
        }

        private List<Object> runConcurrently(int workers, java.util.function.IntFunction<Object> task)
                        throws Exception {
                ExecutorService executor = Executors.newFixedThreadPool(workers);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<Object>> futures = new ArrayList<>();
                try {
                        for (int i = 0; i < workers; i++) {
                                final int index = i;
                                futures.add(executor.submit(() -> {
                                        start.await(15, TimeUnit.SECONDS);
                                        return task.apply(index);
                                }));
                        }
                        start.countDown();
                        List<Object> results = new ArrayList<>();
                        for (Future<Object> future : futures) {
                                results.add(future.get(30, TimeUnit.SECONDS));
                        }
                        return results;
                } finally {
                        executor.shutdownNow();
                        executor.awaitTermination(10, TimeUnit.SECONDS);
                }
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
                                false,
                                ISSUED_AT);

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
                                true,
                                ISSUED_AT);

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

