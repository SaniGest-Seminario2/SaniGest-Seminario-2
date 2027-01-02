package com.sanigest.company.service;

import com.sanigest.company.config.properties.InvitationProperties;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.query.InvitationQuery;
import com.sanigest.company.dtos.view.CompanyAccess;
import com.sanigest.company.dtos.view.DeclinedInvitation;
import com.sanigest.company.dtos.view.InvitationView;
import com.sanigest.company.dtos.view.MyInvitationView;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.action.AuditAction;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.exceptions.InvitationErrors;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Administrative life cycle of invitations: querying, revoking and resending, plus the recipient's inbox.
 * One local transaction per operation and no remote calls (the actor arrives resolved by {@code CompanyManagementFacade}).
 * <p>
 * Concurrency: revoking, resending and accepting lock the same invitation row ({@code FOR UPDATE}), so they are
 * serialized; the second operation sees the status the first one left:
 * <ul>
 *   <li>Revoke ⟂ accept: the first one wins; an ACCEPTED invitation never becomes REVOKED, and a REVOKED one is not
 *   accepted.</li>
 *   <li>Resend ⟂ accept: if the resend wins, the token being accepted no longer matches; if the
 *       acceptance wins, the resend sees ACCEPTED and is rejected.</li>
 *   <li>Resend ⟂ revoke / resend ⟂ resend: the second one sees REVOKED or falls within the minimum wait.</li>
 * </ul>
 * The actor's membership is read with {@code FOR SHARE} so that the authorization does not become outdated before writing.
 */
@Service
public class InvitationManagementService {

    static final int MAX_RECIPIENT_INVITATIONS = 100;

    private static final Logger log = LoggerFactory.getLogger(InvitationManagementService.class);

    private final CompanyInvitationRepository invitations;
    private final CompanyAuthorizationService authorization;
    private final MembershipManagementPolicy policy;
    private final InvitationTokenGenerator tokenGenerator;
    private final InvitationDeliveryOutbox deliveryOutbox;
    private final InvitationProperties properties;
    private final AuditService audit;
    private final Clock clock;

    public InvitationManagementService(CompanyInvitationRepository invitations,
            CompanyAuthorizationService authorization, MembershipManagementPolicy policy,
            InvitationTokenGenerator tokenGenerator, InvitationDeliveryOutbox deliveryOutbox,
            InvitationProperties properties, AuditService audit, Clock clock) {
        this.invitations = invitations;
        this.authorization = authorization;
        this.policy = policy;
        this.tokenGenerator = tokenGenerator;
        this.deliveryOutbox = deliveryOutbox;
        this.properties = properties;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PageResult<InvitationView> list(Long companyId, UUID actorId, InvitationQuery query) {
        Objects.requireNonNull(query, "query");
        authorization.requirePermission(companyId, actorId, CompanyPermission.INVITATIONS_READ);
        Instant now = clock.instant();
        var roles = query.role() == null ? EnumSet.allOf(CompanyRole.class) : EnumSet.of(query.role());
        String email = query.email() == null || query.email().isBlank() ? "" : EmailNormalizer.normalize(query.email());
        String filter = query.status() == null ? "ALL" : query.status().name();
        var pageable = PageRequest.of(query.page().page(), query.page().size(), sort(query.sort()));
        return PageResult.of(invitations.search(companyId, roles, email, filter, now, pageable),
            companyInvitation -> InvitationView.of(companyInvitation, companyId, now));
    }

    @Transactional(readOnly = true)
    public InvitationView get(Long companyId, UUID actorId, UUID invitationId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.INVITATIONS_READ);
        return invitations.findByCompanyIdAndId(companyId, Objects.requireNonNull(invitationId, "invitationId"))
            .map(companyInvitation -> InvitationView.of(companyInvitation, companyId, clock.instant()))
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, InvitationErrors.NOT_FOUND));
    }

    /**
     * Valid PENDING → REVOKED. Idempotent: if it was already REVOKED its status is returned without writing or
     * auditing.
     * ACCEPTED or expired ⇒ {@link InvitationStateException}. The row is never deleted.
     */
    @Transactional
    public InvitationView revoke(Long companyId, UUID actorId, UUID invitationId) {
        CompanyAccess actor = authorization.requirePermissionLocked(companyId, actorId,
            CompanyPermission.INVITATIONS_REVOKE);
        CompanyInvitation invitation = lockInvitation(companyId, invitationId);
        policy.requireManageableInvitation(actor, invitation.getRole());
        Instant now = clock.instant();
        if (invitation.getStatus() == InvitationStatus.REVOKED) {
            return InvitationView.of(invitation, companyId, now);
        }
        invitation.markRevoked(actorId, now);
        save(invitation);
        deliveryOutbox.appendClosed(invitation, CompanyInvitationClosedEvent.Reason.REVOKED, now);
        audit.record(AuditAction.INVITATION_REVOKED, actorId, companyId, null, "INVITATION", invitation.getId(),
            "role=" + invitation.getRole());
        log.info("Invitation revoked: invitationId={}, companyId={}", invitation.getId(), companyId);
        return InvitationView.of(invitation, companyId, now);
    }

    /**
     * Rotates the token of a valid PENDING invitation, renews its validity and records a new delivery event, all in
     * this transaction. An expired invitation is not reactivated (another one is created). Subject to the minimum wait
     * between sends and to the maximum of resends: a double click or an automatic retry gets RESOURCE_EXHAUSTED with
     * no effects, so no duplicate emails are generated.
     */
    @Transactional
    public InvitationView resend(Long companyId, UUID actorId, UUID invitationId) {
        CompanyAccess actor = authorization.requirePermissionLocked(companyId, actorId,
            CompanyPermission.INVITATIONS_RESEND);
        CompanyInvitation invitation = lockInvitation(companyId, invitationId);
        policy.requireManageableInvitation(actor, invitation.getRole());
        Instant now = clock.instant();
        switch (invitation.getStatus()) {
            case ACCEPTED -> throw new InvitationStateException(Reason.ALREADY_ACCEPTED);
            case REVOKED -> throw new InvitationStateException(Reason.REVOKED);
            case EXPIRED -> throw new InvitationStateException(Reason.EXPIRED);
            case DECLINED -> throw new InvitationStateException(Reason.DECLINED);
            case PENDING -> {
                if (invitation.isExpired(now)) {
                    throw new InvitationStateException(Reason.EXPIRED);
                }
            }
        }
        Duration sinceLastSend = Duration.between(invitation.getLastSentAt(), now);
        if (sinceLastSend.compareTo(properties.resendCooldown()) < 0) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, InvitationErrors.COOLDOWN);
        }
        if (invitation.getResendCount() >= properties.maxResends()) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, InvitationErrors.MAX_RESENDS);
        }

        var token = tokenGenerator.generate();
        // The validity is the delivery version (uk_outbox_invitation_delivery, supersession in Notification
        // Service): it must grow on each resend even if the configured TTL was shortened since the previous send.
        Instant renewed = properties.expirationFrom(now);
        if (!renewed.isAfter(invitation.getExpiresAt())) {
            renewed = invitation.getExpiresAt().plusMillis(1);
        }
        invitation.rotateToken(token.tokenHash(), now, renewed);
        save(invitation);
        UUID eventId = deliveryOutbox.append(invitation, invitation.getCompany(), token.rawToken(), now);
        audit.record(AuditAction.INVITATION_RESENT, actorId, companyId, null, "INVITATION", invitation.getId(),
            "resendCount=" + invitation.getResendCount() + ",eventId=" + eventId);
        log.info("Invitation resent: invitationId={}, companyId={}, resendCount={}, eventId={}",
            invitation.getId(), companyId, invitation.getResendCount(), eventId);
        return InvitationView.of(invitation, companyId, now);
    }

    /**
     * The recipient declines a valid PENDING invitation: it becomes DECLINED (terminal), without a membership, and can
     * no longer be accepted, revoked or resent. It does not require the token: the authorization is the actor's
     * <b>current</b> verified email (JWT checked against User Service), which must match the invitation's. A nonexistent
     * invitation or another recipient's gives the same error as in the acceptance, so as not to reveal anything.
     * <p>
     * The row is locked ({@code FOR UPDATE}) same as when accepting, revoking and resending: those operations are
     * serialized and whichever comes later sees the terminal status. If the same recipient declines again, the result is
     * returned without writing or auditing.
     */
    @Transactional
    public DeclinedInvitation decline(UUID invitationId, CurrentUserIdentity recipient) {
        Objects.requireNonNull(recipient, "recipient");
        if (!recipient.emailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
        CompanyInvitation invitation = invitations.findByIdForUpdate(Objects.requireNonNull(invitationId, "invitationId"))
            .filter(companyInvitation -> companyInvitation.getEmail()
                .equals(EmailNormalizer.toCanonical(recipient.email())))
            .orElseThrow(() -> new ServiceException(ErrorCode.PERMISSION_DENIED, InvitationErrors.INVALID_INVITATION));
        Long companyId = invitation.getCompany().getId();
        Instant now = clock.instant();
        if (invitation.getStatus() == InvitationStatus.DECLINED
                && recipient.userId().equals(invitation.getDeclinedBy())) {
            return new DeclinedInvitation(invitation.getId(), companyId, InvitationStatus.DECLINED,
                invitation.getDeclinedAt(), true);
        }
        invitation.markDeclined(recipient.userId(), now);
        save(invitation);
        deliveryOutbox.appendClosed(invitation, CompanyInvitationClosedEvent.Reason.DECLINED, now);
        audit.record(AuditAction.INVITATION_DECLINED, recipient.userId(), companyId, recipient.userId(), "INVITATION",
            invitation.getId(), "role=" + invitation.getRole());
        log.info("Invitation declined by the recipient: invitationId={}, companyId={}", invitation.getId(), companyId);
        return new DeclinedInvitation(invitation.getId(), companyId, invitation.getStatus(), invitation.getDeclinedAt(),
            false);
    }

    /**
     * Valid PENDING invitations for the recipient's verified email, in every company. They can accept or decline
     * them without the link's token: both operations check the verified email again.
     *
     * @param recipient identity resolved with the JWT's email already checked against User Service
     */
    @Transactional(readOnly = true)
    public List<MyInvitationView> listForRecipient(CurrentUserIdentity recipient) {
        Objects.requireNonNull(recipient, "recipient");
        if (!recipient.emailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
        String email = EmailNormalizer.toCanonical(recipient.email());
        return invitations.findPendingForRecipient(email, clock.instant(), PageRequest.of(0, MAX_RECIPIENT_INVITATIONS))
            .stream()
            .map(companyInvitation -> new MyInvitationView(companyInvitation.getId(),
                companyInvitation.getCompany().getId(), companyInvitation.getCompany().getName(),
                companyInvitation.getRole(),
                companyInvitation.getCreatedAt(), companyInvitation.getExpiresAt()))
            .toList();
    }

    private CompanyInvitation lockInvitation(Long companyId, UUID invitationId) {
        return invitations.findByCompanyIdAndIdForUpdate(companyId, Objects.requireNonNull(invitationId, "invitationId"))
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, InvitationErrors.NOT_FOUND));
    }

    private void save(CompanyInvitation invitation) {
        try {
            invitations.saveAndFlush(invitation);
        } catch (OptimisticLockingFailureException exception) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, InvitationErrors.CONCURRENT_CHANGE);
        }
    }

    private static Sort sort(InvitationQuery.Sort sort) {
        var tiebreak = Sort.Order.asc("id");
        return switch (sort == null ? InvitationQuery.Sort.CREATED_AT_DESC : sort) {
            case CREATED_AT_DESC -> Sort.by(Sort.Order.desc("createdAt"), tiebreak);
            case CREATED_AT_ASC -> Sort.by(Sort.Order.asc("createdAt"), tiebreak);
            case EXPIRES_AT_ASC -> Sort.by(Sort.Order.asc("expiresAt"), tiebreak);
            case EXPIRES_AT_DESC -> Sort.by(Sort.Order.desc("expiresAt"), tiebreak);
        };
    }
}
