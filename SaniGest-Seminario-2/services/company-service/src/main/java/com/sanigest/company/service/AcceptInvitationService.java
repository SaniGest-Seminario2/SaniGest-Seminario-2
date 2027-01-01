package com.sanigest.company.service;

import com.sanigest.company.dtos.command.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.AcceptedCompanyInvitation;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Use case: the authenticated recipient accepts an invitation. A single local PostgreSQL transaction and no remote calls:
 * the identity arrives already resolved (see {@link CompanyInvitationFacade}).
 * <p>
 * Order:
 * <ol>
 *   <li>Actor present and with a verified email; token, if it comes, with the generated format.</li>
 *   <li>Invitation read with {@code SELECT ... FOR UPDATE}: it serializes concurrent acceptances.</li>
 *   <li>The actor's verified email equal to the invitation's <b>and</b>, if presented, the right token (constant
 *       time). If the invitation does not exist, the token does not match or the recipient is another one, the error is
 *       the same
 *       ({@link InvitationErrors#INVALID_INVITATION}): nothing about the invitation is revealed before this check.</li>
 *   <li>Status: ACCEPTED by this same user ⇒ idempotent repetition (no writes). Revoked or
 *       expired ⇒ {@link InvitationStateException}.</li>
 *   <li>Previous membership in the company, read with {@code FOR UPDATE} (it serializes with suspending/removing):
 *       ACTIVE ⇒ ALREADY_EXISTS; SUSPENDED ⇒ PERMISSION_DENIED (an invitation does not bypass a suspension);
 *       INACTIVE (removed) ⇒ they rejoin with the invitation's role.</li>
 *   <li>{@code markAccepted} + INSERT of the ACTIVE membership with the role <b>from the invitation</b>, both in this
 *       transaction. {@code uk_company_memberships_company_user} is the final guarantee against duplicates.</li>
 * </ol>
 * It requires neither a previous membership nor company permissions: the authorization is the recipient's verified
 * identity, same as when declining ({@link InvitationManagementService#decline}). The token is optional because whoever
 * signs up after opening the link may lose it when verifying their email in another tab; their verified email already
 * proves they control the mailbox it was sent to. If it is presented, it must be the current one. It does not publish to
 * Kafka directly (the closing goes through the outbox), sends no emails and does not touch Keycloak.
 */
@Service
public class AcceptInvitationService {

    private static final Logger log = LoggerFactory.getLogger(AcceptInvitationService.class);

    private final CompanyInvitationRepository invitations;
    private final CompanyMembershipRepository memberships;
    private final SubscriptionAccessService subscriptions;
    private final InvitationTokenGenerator tokenGenerator;
    private final AuditService audit;
    private final InvitationDeliveryOutbox deliveryOutbox;
    private final Clock clock;

    public AcceptInvitationService(
        CompanyInvitationRepository invitations,
        CompanyMembershipRepository memberships,
        SubscriptionAccessService subscriptions,
        InvitationTokenGenerator tokenGenerator,
        AuditService audit,
        InvitationDeliveryOutbox deliveryOutbox,
        Clock clock
    ) {
        this.invitations = invitations;
        this.memberships = memberships;
        this.subscriptions = subscriptions;
        this.tokenGenerator = tokenGenerator;
        this.audit = audit;
        this.deliveryOutbox = deliveryOutbox;
        this.clock = clock;
    }

    /**
     * @param currentUser identity resolved and validated by {@code CurrentUserResolver}; never client data
     */
    @Transactional
    public AcceptedCompanyInvitation acceptInvitation(AcceptCompanyInvitationCommand command,
            CurrentUserIdentity currentUser) {
        requireVerifiedActor(currentUser);
        if (command == null) {
            throw invalidArgument("acceptRequestRequired");
        }
        // Format before touching the database. The received token is never transformed.
        if (command.token() != null && !InvitationTokenGenerator.isWellFormedToken(command.token())) {
            throw invalidArgument("invalidInvitationToken");
        }
        UUID userId = currentUser.userId();
        String recipient = EmailNormalizer.toCanonical(currentUser.email());

        CompanyInvitation invitation = invitations.findByIdForUpdate(command.invitationId())
            .orElseThrow(InvitationErrors::invalidInvitation);
        // Both checks before looking at the status; same error so as not to reveal which one failed.
        boolean tokenMatches = command.token() == null
            || tokenGenerator.matches(command.token(), invitation.getTokenHash());
        if (!tokenMatches || !invitation.getEmail().equals(recipient)) {
            throw InvitationErrors.invalidInvitation();
        }

        Long companyId = invitation.getCompany().getId();
        if (invitation.getStatus() == InvitationStatus.ACCEPTED) {
            return replayAcceptance(invitation, companyId, userId);
        }
        Instant now = clock.instant();
        requireAcceptable(invitation, now);

        var existing = memberships.findByCompanyIdAndUserIdForUpdate(companyId, userId);
        if (existing.isPresent() && existing.get().getStatus() != MembershipStatus.INACTIVE) {
            // An invitation can neither change a membership's role nor bypass a suspension.
            throw existing.get().getStatus() == MembershipStatus.ACTIVE
                ? new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.ALREADY_MEMBER)
                : new ServiceException(ErrorCode.PERMISSION_DENIED, InvitationErrors.MEMBERSHIP_NOT_ACTIVE);
        }

        subscriptions.requireSeatToActivate(companyId, invitation.getRole());
        invitation.markAccepted(userId, now);
        CompanyMembership membership;
        boolean rejoined = existing.isPresent();
        if (rejoined) {
            // Removed: they rejoin on the same row (it keeps the history and the company-user uniqueness).
            membership = existing.get();
            membership.rejoin(invitation.getRole());
            membership = saveMembership(membership);
        } else {
            membership = insertMembership(new CompanyMembership(invitation.getCompany(), userId, invitation.getRole()));
        }
        try {
            invitations.saveAndFlush(invitation);
        } catch (OptimisticLockingFailureException exception) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.CONCURRENT_CHANGE);
        }
        deliveryOutbox.appendClosed(invitation, CompanyInvitationClosedEvent.Reason.ACCEPTED, now);
        audit.record(AuditAction.INVITATION_ACCEPTED, userId, companyId, userId, "INVITATION", invitation.getId(),
            "role=" + invitation.getRole());
        if (rejoined) {
            audit.record(AuditAction.MEMBER_REJOINED, userId, companyId, userId, "MEMBERSHIP", membership.getId(),
                "role=" + invitation.getRole());
        }

        log.info("Invitation accepted: invitationId={}, companyId={}, membershipId={}, role={}",
            invitation.getId(), companyId, membership.getId(), invitation.getRole());
        return new AcceptedCompanyInvitation(invitation.getId(), membership.getId(), companyId, userId,
            membership.getRole(), membership.getStatus(), invitation.getStatus(), invitation.getAcceptedAt(), false);
    }

    /**
     * The invitation is already ACCEPTED. If this same user accepted it and their membership exists, the
     * <b>current</b> status is returned without writing anything (the original response may have been lost).
     * Otherwise, conflict.
     */
    private AcceptedCompanyInvitation replayAcceptance(CompanyInvitation invitation, Long companyId, UUID userId) {
        if (!userId.equals(invitation.getAcceptedBy())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.ALREADY_ACCEPTED);
        }
        CompanyMembership membership = memberships.findByCompanyIdAndUserId(companyId, userId)
            .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.ALREADY_ACCEPTED));
        log.info("Repeated acceptance without effects: invitationId={}, companyId={}, membershipStatus={}",
            invitation.getId(), companyId, membership.getStatus());
        return new AcceptedCompanyInvitation(invitation.getId(), membership.getId(), companyId, userId,
            membership.getRole(), membership.getStatus(), invitation.getStatus(), invitation.getAcceptedAt(), true);
    }

    private CompanyMembership saveMembership(CompanyMembership membership) {
        try {
            return memberships.saveAndFlush(membership);
        } catch (OptimisticLockingFailureException exception) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.CONCURRENT_CHANGE);
        }
    }

    private static void requireAcceptable(CompanyInvitation invitation, Instant now) {
        switch (invitation.getStatus()) {
            case REVOKED -> throw new InvitationStateException(Reason.REVOKED);
            case EXPIRED -> throw new InvitationStateException(Reason.EXPIRED);
            case PENDING -> {
                if (invitation.isExpired(now)) {
                    throw new InvitationStateException(Reason.EXPIRED);
                }
            }
            case ACCEPTED -> throw new InvitationStateException(Reason.ALREADY_ACCEPTED);
            case DECLINED -> throw new InvitationStateException(Reason.DECLINED);
        }
    }

    /**
     * Explicit flush: a uniqueness violation happens here and is translated, instead of appearing at commit. This
     * flush also writes the invitation's pending UPDATE (Hibernate flushes the whole context), so the version
     * conflict is translated here too.
     */
    private CompanyMembership insertMembership(CompanyMembership membership) {
        try {
            return memberships.saveAndFlush(membership);
        } catch (OptimisticLockingFailureException exception) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.CONCURRENT_CHANGE);
        } catch (DataIntegrityViolationException exception) {
            if (CompanyInvitationService.violatesConstraint(exception,
                CompanyMembership.COMPANY_USER_UNIQUE_CONSTRAINT)) {
                // Another transaction created this user's membership in the company between the read and the INSERT.
                throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.ALREADY_MEMBER);
            }
            throw exception;
        }
    }

    private static void requireVerifiedActor(CurrentUserIdentity currentUser) {
        if (currentUser == null) {
            throw CommonErrors.authenticationRequired();
        }
        // CurrentUserResolver already rejects it; it is repeated because the service can be invoked from another component.
        if (!currentUser.emailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
    }

    private static ServiceException invalidArgument(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}
