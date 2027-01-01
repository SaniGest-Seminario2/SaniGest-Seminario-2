package com.sanigest.user.service;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.CorrelationId;
import com.sanigest.user.dtos.AuthenticatedIdentity;
import com.sanigest.user.entity.IdentityAuditEvent;
import com.sanigest.user.entity.User;
import com.sanigest.user.enums.IdentityAuditAction;
import com.sanigest.user.enums.UserStatus;
import com.sanigest.user.repository.IdentityAuditEventRepository;
import com.sanigest.user.repository.UserRepository;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Provisions and synchronizes the local identity from an already validated access token (signature, issuer, audience,
 * type and algorithm are checked by {@code libraries/security} before getting here).
 *
 * <p>Rules, in this order: the identity is (issuer, subject), never the email; the email must be verified; the row is
 * locked ({@code FOR UPDATE}); if it does not exist it is created with idempotent provisioning; if it exists, the
 * internal status is validated first (a suspended or deactivated account is neither reactivated nor modified); then
 * only the fields whose source of truth is Keycloak are applied, and only if the token is more recent ({@code iat})
 * than the last one applied. The internal UUID never changes.
 */
@Service
public class UserProvisioningService {

        private static final Logger log = LoggerFactory.getLogger(UserProvisioningService.class);

        static final String EMAIL_IN_USE = "The email already belongs to another account";

        private final UserRepository repository;
        private final IdentityAuditEventRepository auditRepository;
        private final Clock clock;

        public UserProvisioningService(UserRepository repository, IdentityAuditEventRepository auditRepository,
                        Clock clock) {
                this.repository = repository;
                this.auditRepository = auditRepository;
                this.clock = clock;
        }

        @Transactional
        public User provision(AuthenticatedIdentity identity) {
                validate(identity);

                var existing = repository.findByIdentityForUpdate(identity.issuer(), identity.subject());
                if (existing.isEmpty()) {
                        return createIfAbsent(identity);
                }
                User user = existing.get();
                validateStatus(user);
                synchronize(user, identity);
                return user;
        }

        private User createIfAbsent(AuthenticatedIdentity identity) {
                String email = User.canonicalEmail(identity.email());
                int insertedRows = repository.insertIfAbsent(UUID.randomUUID(), identity.issuer(),
                                identity.subject(), identity.firstName().strip(), identity.lastName().strip(), email,
                                identity.issuedAt());

                // If another transaction won the race for the same identity, here it waits for it to commit.
                User user = repository.findByIdentityForUpdate(identity.issuer(), identity.subject())
                                .orElseThrow(() -> {
                                        if (insertedRows == 0 && repository.existsByCanonicalEmail(email)) {
                                                return new ServiceException(ErrorCode.ALREADY_EXISTS, EMAIL_IN_USE);
                                        }
                                        return new ServiceException(ErrorCode.INTERNAL,
                                                        "The user could not be provisioned");
                                });
                if (insertedRows == 1) {
                        audit(IdentityAuditAction.USER_PROVISIONED, user.getId(), null, identity);
                        return user;
                }
                validateStatus(user);
                synchronize(user, identity);
                return user;
        }

        private void synchronize(User user, AuthenticatedIdentity identity) {
                if (user.isStaleIdentity(identity.issuedAt())) {
                        // A token equal to or older than the last one applied reverts nothing: the answer is the
                        // stored state.
                        return;
                }
                String email = User.canonicalEmail(identity.email());
                if (!email.equals(User.canonicalEmail(user.getEmail()))
                                && repository.existsOtherWithEmail(email, user.getId())) {
                        throw new ServiceException(ErrorCode.ALREADY_EXISTS, EMAIL_IN_USE);
                }
                Set<String> changed = user.synchronizeIdentity(identity.firstName(), identity.lastName(),
                                identity.email(), identity.emailVerified(), identity.issuedAt());
                if (changed.isEmpty()) {
                        return;
                }
                try {
                        repository.saveAndFlush(user);
                } catch (DataIntegrityViolationException exception) {
                        // Race with another account that took the same email between the check and the write: the
                        // unique constraint decides; the transaction is fully rolled back.
                        throw new ServiceException(ErrorCode.ALREADY_EXISTS, EMAIL_IN_USE);
                }
                audit(changed.contains("email") ? IdentityAuditAction.EMAIL_CHANGED
                                : IdentityAuditAction.PROFILE_SYNCHRONIZED, user.getId(), changed, identity);
                log.info("Identity synchronized userId={} fields={}", user.getId(), String.join(",", changed));
        }

        private void audit(IdentityAuditAction action, UUID userId, Set<String> changed,
                        AuthenticatedIdentity identity) {
                auditRepository.save(new IdentityAuditEvent(clock.instant(), action, userId,
                                changed == null ? null : String.join(",", changed), identity.issuedAt(),
                                CorrelationId.current()));
        }

        private void validate(AuthenticatedIdentity identity) {
                if (identity == null || isBlank(identity.issuer()) || isBlank(identity.subject())) {
                        throw CommonErrors.invalidIdentity();
                }
                if (identity.issuedAt() == null) {
                        // Without iat the change cannot be ordered with respect to those already applied.
                        throw CommonErrors.invalidIdentity();
                }
                if (!identity.emailVerified()) {
                        throw new ServiceException(ErrorCode.PERMISSION_DENIED,
                                        CommonErrors.EMAIL_NOT_VERIFIED);
                }
                if (isBlank(identity.firstName()) || isBlank(identity.lastName()) || isBlank(identity.email())) {
                        throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                                        "incompleteProfile");
                }
        }

        private void validateStatus(User user) {
                if (user.getStatus() != UserStatus.ACTIVE) {
                        throw CommonErrors.accountInactive();
                }
        }

        private boolean isBlank(String value) {
                return value == null || value.isBlank();
        }
}
