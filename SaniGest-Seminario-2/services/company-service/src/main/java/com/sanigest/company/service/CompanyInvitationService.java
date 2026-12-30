package com.sanigest.company.service;

import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.config.InvitationProperties;
import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
import com.sanigest.company.policy.CompanyRoleDelegationPolicy;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.EmailNormalizer;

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

    static final String PENDING_EXISTS = "Ya existe una invitación pendiente para este correo en la empresa";
    static final String CONCURRENT_CHANGE = "La invitación fue modificada por otra operación; inténtalo de nuevo";
    static final String SELF_INVITATION = "No puede invitarse a sí mismo";

    private static final Logger log = LoggerFactory.getLogger(CompanyInvitationService.class);

    private final CompanyRepository companies;
    private final CompanyInvitationRepository invitations;
    private final CompanyAuthorizationService authorization;
    private final SubscriptionAccess subscriptions;
    private final CompanyRoleDelegationPolicy delegationPolicy;
    private final InvitationTokenGenerator tokenGenerator;
    private final InvitationProperties properties;
    private final InvitationDeliveryOutbox deliveryOutbox;
    private final AuditTrail audit;
    private final Clock clock;

    public CompanyInvitationService(
        CompanyRepository companies,
        CompanyInvitationRepository invitations,
        CompanyAuthorizationService authorization,
        SubscriptionAccess subscriptions,
        CompanyRoleDelegationPolicy delegationPolicy,
        InvitationTokenGenerator tokenGenerator,
        InvitationProperties properties,
        InvitationDeliveryOutbox deliveryOutbox,
        AuditTrail audit,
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
            throw invalid("La solicitud de invitación es obligatoria");
        }
        requireValidCompanyId(command.companyId());
        String email = EmailNormalizer.normalize(command.email());
        CompanyRole role = requireRequestableRole(command.role());

        // A single query: ACTIVE membership in this company + permission. It returns the role with which the delegation is
        // evaluated.
        CompanyAccess access = authorization.requirePermission(command.companyId(), currentUser.userId(),
            CompanyPermission.MEMBERS_INVITE);
        delegationPolicy.requireDelegableRole(access.role(), role);

        if (email.equals(EmailNormalizer.canonical(currentUser.email()))) {
            throw invalid(SELF_INVITATION);
        }

        Company company = companies.findById(access.companyId())
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, "Empresa no encontrada"));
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
        return result(saved, company.getId());
    }

    /** Valid pending one → conflict. Expired pending one → EXPIRED, written before the new INSERT. */
    private void expireOrReject(CompanyInvitation pending, Instant now) {
        if (!pending.isExpired(now)) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, PENDING_EXISTS);
        }
        pending.markExpired(now);
        try {
            // Hibernate runs INSERTs before UPDATEs when flushing: without this flush, the new invitation's
            // INSERT would clash with the partial index that still sees the previous one as PENDING.
            invitations.saveAndFlush(pending);
        } catch (OptimisticLockingFailureException e) {
            // Another transaction modified the same invitation (e.g. another concurrent creation that already expired it).
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
        }
    }

    /**
     * Explicit flush so that a violation happens here and not when committing. After the exception the
     * transaction is marked for rollback and is not used again: the error is only translated and propagated.
     */
    private CompanyInvitation insert(CompanyInvitation invitation) {
        try {
            return invitations.saveAndFlush(invitation);
        } catch (DataIntegrityViolationException e) {
            if (violates(e, CompanyInvitation.PENDING_EMAIL_UNIQUE_INDEX)) {
                // Another concurrent request created the pending invitation between the check and the INSERT.
                throw new ServiceException(ErrorCode.ALREADY_EXISTS, PENDING_EXISTS);
            }
            throw e;
        }
    }

    static boolean violates(Throwable error, String constraint) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
                String name = cve.getConstraintName();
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
            throw invalid("Identificador de empresa inválido");
        }
    }

    private static CompanyRole requireRequestableRole(CompanyRole role) {
        if (role == null) {
            throw invalid("El rol es obligatorio");
        }
        if (role == CompanyRole.OWNER) {
            throw invalid("El rol OWNER no puede asignarse mediante invitaciones");
        }
        return role;
    }

    private static CreatedCompanyInvitation result(CompanyInvitation invitation, Long companyId) {
        return new CreatedCompanyInvitation(invitation.getId(), companyId, invitation.getEmail(),
            invitation.getRole(), invitation.getStatus(), invitation.getInvitedBy(), invitation.getCreatedAt(),
            invitation.getExpiresAt());
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}
