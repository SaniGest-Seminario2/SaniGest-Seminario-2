package com.sanigest.company.service;

import com.sanigest.company.config.properties.InvitationProperties;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.CompanyAccess;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.hibernate.exception.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use case: creating a company invitation. Everything happens in a single local PostgreSQL transaction and without remote
 * calls: the actor's identity arrives already resolved by {@code CurrentUserResolver} (see {@link CompanyInvitationFacade}).
 * <p>
 * Order: validate the request → authorize (active membership + MEMBERS_INVITE in <b>this</b> company) → delegation policy →
 * self-invitation → previous pending invitation → seat in the plan → token → persist the invitation → encrypt the token →
 * record {@code company.invitation.created.v1} in the outbox. Nothing about the invitations is queried before authorizing, and
 * the token is only generated once everything before it passed.
 * <p>
 * The invitation and its event are saved in the same transaction: if either of them fails (or the encryption, or the
 * serialization), everything is rolled back, including the expiry of a previous invitation. It creates no users or
 * memberships, does not talk to Kafka and sends no emails.
 */
@Service
public class CompanyInvitationService {

    private static final Logger log = LoggerFactory.getLogger(CompanyInvitationService.class);

    private final CompanyRepository companies;
    private final CompanyInvitationRepository invitations;
    private final CompanyAuthorizationService authorization;
    private final SubscriptionAccessService subscriptions;
    private final CompanyRoleDelegationPolicy delegationPolicy;
    private final InvitationTokenGenerator tokenGenerator;
    private final InvitationProperties properties;
    private final InvitationDeliveryOutbox deliveryOutbox;
    private final AuditService audit;
    private final Clock clock;

    public CompanyInvitationService(
        CompanyRepository companies,
        CompanyInvitationRepository invitations,
        CompanyAuthorizationService authorization,
        SubscriptionAccessService subscriptions,
        CompanyRoleDelegationPolicy delegationPolicy,
        InvitationTokenGenerator tokenGenerator,
        InvitationProperties properties,
        InvitationDeliveryOutbox deliveryOutbox,
        AuditService audit,
        Clock clock
    ) {
        this.companies = companies;
        this.invitations = invitations;
        this.authorization = authorization;
        this.subscriptions = subscriptions;
        this.delegationPolicy = delegationPolicy;
        this.tokenGenerator = tokenGenerator;
        this.properties = properties;
        this.deliveryOutbox = deliveryOutbox;
        this.audit = audit;
        this.clock = clock;
    }

    /**
     * @param currentUser identity resolved and validated by {@code CurrentUserResolver}; never client data
     */
    @Transactional
    public CreatedCompanyInvitation createInvitation(CreateCompanyInvitationCommand command, CurrentUserIdentity currentUser) {
        requireVerifiedActor(currentUser);
        if (command == null) {
            throw invalidArgument("invitationRequestRequired");
        }
        requireValidCompanyId(command.companyId());
        String email = EmailNormalizer.normalize(command.email());
        CompanyRole role = requireRequestableRole(command.role());

        // A single query: ACTIVE membership in this company + permission. It returns the role with which the delegation is
        // evaluated.
        CompanyAccess access = authorization.requirePermission(command.companyId(), currentUser.userId(),
            CompanyPermission.MEMBERS_INVITE);
        delegationPolicy.requireDelegableRole(access.role(), role);

        if (email.equals(EmailNormalizer.toCanonical(currentUser.email()))) {
            throw invalidArgument(InvitationErrors.SELF_INVITATION);
        }

        Company company = companies.findById(access.companyId())
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Company not found"));
        Instant now = clock.instant();

        invitations.findByCompanyIdAndEmailAndStatus(company.getId(), email, InvitationStatus.PENDING)
            .ifPresent(pending -> expireOrReject(pending, now));
        subscriptions.requireSeatToInvite(company.getId(), role);

        var token = tokenGenerator.generate();
        var invitation = new CompanyInvitation(company, email, role, token.tokenHash(), currentUser.userId(), now,
            properties.expirationFrom(now));
        CompanyInvitation saved = insert(invitation);

        UUID eventId = deliveryOutbox.append(saved, company, token.rawToken(), now);
        audit.record(AuditAction.INVITATION_CREATED, currentUser.userId(), company.getId(), null, "INVITATION",
            saved.getId(), "role=" + role + ",eventId=" + eventId);
        log.info("Invitation created: invitationId={}, companyId={}, role={}, eventId={}",
            saved.getId(), company.getId(), role, eventId);
        return toCreatedInvitation(saved, company.getId());
    }

    /** Valid pending one → conflict. Expired pending one → EXPIRED, written before the new INSERT. */
    private void expireOrReject(CompanyInvitation pending, Instant now) {
        if (!pending.isExpired(now)) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.PENDING_EXISTS);
        }
        pending.markExpired(now);
        try {
            // Hibernate runs INSERTs before UPDATEs when flushing: without this flush, the new invitation's
            // INSERT would clash with the partial index that still sees the previous one as PENDING.
            invitations.saveAndFlush(pending);
        } catch (OptimisticLockingFailureException exception) {
            // Another transaction modified the same invitation (e.g. another concurrent creation that already expired it).
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.CONCURRENT_CHANGE);
        }
    }

    /**
     * Explicit flush so that a violation happens here and not when committing. After the exception the
     * transaction is marked for rollback and is not used again: the error is only translated and propagated.
     */
    private CompanyInvitation insert(CompanyInvitation invitation) {
        try {
            return invitations.saveAndFlush(invitation);
        } catch (DataIntegrityViolationException exception) {
            if (violatesConstraint(exception, CompanyInvitation.PENDING_EMAIL_UNIQUE_INDEX)) {
                // Another concurrent request created the pending invitation between the check and the INSERT.
                throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.PENDING_EXISTS);
            }
            throw exception;
        }
    }

    static boolean violatesConstraint(Throwable error, String constraint) {
        for (Throwable throwable = error; throwable != null; throwable = throwable.getCause()) {
            if (throwable instanceof ConstraintViolationException constraintViolation
                && constraintViolation.getConstraintName() != null) {
                String name = constraintViolation.getConstraintName();
                return name.equalsIgnoreCase(constraint) || name.toLowerCase().endsWith("." + constraint);
            }
        }
        return false;
    }

    private static void requireVerifiedActor(CurrentUserIdentity currentUser) {
        if (currentUser == null) {
            throw CommonErrors.authenticationRequired();
        }
        // CurrentUserResolver already rejects it; it is repeated in case the service is invoked from another internal component.
        if (!currentUser.emailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
    }

    private static void requireValidCompanyId(Long companyId) {
        if (companyId == null || companyId <= 0) {
            throw invalidArgument("invalidCompanyId");
        }
    }

    private static CompanyRole requireRequestableRole(CompanyRole role) {
        if (role == null) {
            throw invalidArgument("roleRequired");
        }
        if (role == CompanyRole.OWNER) {
            throw invalidArgument("ownerByInvitation");
        }
        return role;
    }

    private static CreatedCompanyInvitation toCreatedInvitation(CompanyInvitation invitation, Long companyId) {
        return new CreatedCompanyInvitation(invitation.getId(), companyId, invitation.getEmail(),
            invitation.getRole(), invitation.getStatus(), invitation.getInvitedBy(), invitation.getCreatedAt(),
            invitation.getExpiresAt());
    }

    private static ServiceException invalidArgument(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}
