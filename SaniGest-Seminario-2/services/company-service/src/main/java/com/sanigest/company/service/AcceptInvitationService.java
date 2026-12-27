package com.sanigest.company.service;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.company.dtos.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.AcceptedCompanyInvitation;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.entity.CompanyMembership;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.repository.CompanyMembershipRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.EmailNormalizer;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
 * Caso de uso: el destinatario autenticado acepta una invitación. Una única transacción local de PostgreSQL y
 * ninguna llamada remota: la identidad llega ya resuelta (ver {@link CompanyInvitationFacade}).
 * <p>
 * Orden:
 * <ol>
 *   <li>Actor presente y con correo verificado; token, si viene, con el formato generado.</li>
 *   <li>Invitación leída con {@code SELECT ... FOR UPDATE}: serializa las aceptaciones concurrentes.</li>
 *   <li>Correo verificado del actor igual al de la invitación <b>y</b>, si se presentó, token correcto (tiempo
 *       constante). Si la invitación no existe, el token no coincide o el destinatario es otro, el error es el mismo
 *       ({@link #INVALID_INVITATION}): no se revela nada de la invitación antes de esta prueba.</li>
 *   <li>Estado: ACCEPTED por este mismo usuario ⇒ repetición idempotente (sin escrituras). Revocada o
 *       vencida ⇒ {@link InvitationStateException}.</li>
 *   <li>Membresía previa en la empresa, leída con {@code FOR UPDATE} (serializa con suspender/dar de baja):
 *       ACTIVE ⇒ ALREADY_EXISTS; SUSPENDED ⇒ PERMISSION_DENIED (una invitación no evade una suspensión);
 *       INACTIVE (dado de baja) ⇒ se reincorpora con el rol de la invitación.</li>
 *   <li>{@code markAccepted} + INSERT de la membresía ACTIVE con el rol <b>de la invitación</b>, ambos en esta
 *       transacción. {@code uk_company_memberships_company_user} es la garantía final contra duplicados.</li>
 * </ol>
 * No exige membresía previa ni permisos empresariales: la autorización es la identidad verificada del destinatario,
 * igual que al rechazar ({@link InvitationManagementService#decline}). El token es opcional porque quien se registra tras
 * abrir el enlace puede perderlo al verificar su correo en otra pestaña; su correo verificado ya prueba que controla el
 * buzón al que se envió. Si se presenta, se exige que sea el vigente. No publica a Kafka directamente (el cierre va por
 * outbox), no envía correos y no toca Keycloak.
 */
@Service
public class AcceptInvitationService {

    /** Mensaje único para invitación inexistente, token incorrecto o destinatario distinto. */
    static final String INVALID_INVITATION = "La invitación no es válida o no corresponde a tu cuenta";
    static final String ALREADY_MEMBER = "Ya es miembro de esta empresa";
    static final String MEMBERSHIP_NOT_ACTIVE = "Su membresía en esta empresa no está activa";
    static final String ALREADY_ACCEPTED = "La invitación ya fue aceptada";
    static final String CONCURRENT_CHANGE = "La invitación fue modificada por otra operación; inténtalo de nuevo";

    private static final Logger log = LoggerFactory.getLogger(AcceptInvitationService.class);

    private final CompanyInvitationRepository invitations;
    private final CompanyMembershipRepository memberships;
    private final SubscriptionAccess subscriptions;
    private final InvitationTokenGenerator tokenGenerator;
    private final AuditTrail audit;
    private final InvitationDeliveryOutbox deliveryOutbox;
    private final Clock clock;

    public AcceptInvitationService(
        CompanyInvitationRepository invitations,
        CompanyMembershipRepository memberships,
        SubscriptionAccess subscriptions,
        InvitationTokenGenerator tokenGenerator,
        AuditTrail audit,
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
     * @param currentUser identidad resuelta y validada por {@code CurrentUserResolver}; nunca un dato del cliente
     */
    @Transactional
    public AcceptedCompanyInvitation acceptInvitation(AcceptCompanyInvitationCommand command,
            CurrentUserIdentity currentUser) {
        requireVerifiedActor(currentUser);
        if (command == null) {
            throw invalid("La solicitud de aceptación es obligatoria");
        }
        // Formato antes de tocar la base de datos. Nunca se transforma el token recibido.
        if (command.token() != null && !InvitationTokenGenerator.isWellFormedToken(command.token())) {
            throw invalid("El token de invitación es inválido");
        }
        UUID userId = currentUser.userId();
        String recipient = EmailNormalizer.canonical(currentUser.email());

        CompanyInvitation invitation = invitations.findByIdForUpdate(command.invitationId())
            .orElseThrow(AcceptInvitationService::invalidInvitation);
        // Ambas comprobaciones antes de mirar el estado; mismo error para no revelar cuál falló.
        boolean tokenMatches = command.token() == null
            || tokenGenerator.matches(command.token(), invitation.getTokenHash());
        if (!tokenMatches || !invitation.getEmail().equals(recipient)) {
            throw invalidInvitation();
        }

        Long companyId = invitation.getCompany().getId();
        if (invitation.getStatus() == InvitationStatus.ACCEPTED) {
            return replay(invitation, companyId, userId);
        }
        Instant now = clock.instant();
        requireAcceptable(invitation, now);

        var existing = memberships.findByCompanyIdAndUserIdForUpdate(companyId, userId);
        if (existing.isPresent() && existing.get().getStatus() != MembershipStatus.INACTIVE) {
            // Una invitación no puede cambiar el rol de una membresía ni evadir una suspensión.
            throw existing.get().getStatus() == MembershipStatus.ACTIVE
                ? new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_MEMBER)
                : new ServiceException(ErrorCode.PERMISSION_DENIED, MEMBERSHIP_NOT_ACTIVE);
        }

        subscriptions.requireSeatToActivate(companyId, invitation.getRole());
        invitation.markAccepted(userId, now);
        CompanyMembership membership;
        boolean rejoined = existing.isPresent();
        if (rejoined) {
            // Dado de baja: se reincorpora en la misma fila (conserva historial y la unicidad empresa-usuario).
            membership = existing.get();
            membership.rejoin(invitation.getRole());
            membership = saveMembership(membership);
        } else {
            membership = insertMembership(new CompanyMembership(invitation.getCompany(), userId, invitation.getRole()));
        }
        try {
            invitations.saveAndFlush(invitation);
        } catch (OptimisticLockingFailureException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
        }
        deliveryOutbox.appendClosed(invitation, CompanyInvitationClosedEvent.Reason.ACCEPTED, now);
        audit.record(AuditAction.INVITATION_ACCEPTED, userId, companyId, userId, "INVITATION", invitation.getId(),
            "role=" + invitation.getRole());
        if (rejoined) {
            audit.record(AuditAction.MEMBER_REJOINED, userId, companyId, userId, "MEMBERSHIP", membership.getId(),
                "role=" + invitation.getRole());
        }

        log.info("Invitación aceptada: invitationId={}, companyId={}, membershipId={}, role={}",
            invitation.getId(), companyId, membership.getId(), invitation.getRole());
        return new AcceptedCompanyInvitation(invitation.getId(), membership.getId(), companyId, userId,
            membership.getRole(), membership.getStatus(), invitation.getStatus(), invitation.getAcceptedAt(), false);
    }

    /**
     * La invitación ya está ACCEPTED. Si la aceptó este mismo usuario y su membresía existe, se devuelve el estado
     * <b>actual</b> sin escribir nada (la respuesta original pudo perderse). En otro caso, conflicto.
     */
    private AcceptedCompanyInvitation replay(CompanyInvitation invitation, Long companyId, UUID userId) {
        if (!userId.equals(invitation.getAcceptedBy())) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ACCEPTED);
        }
        CompanyMembership membership = memberships.findByCompanyIdAndUserId(companyId, userId)
            .orElseThrow(() -> new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_ACCEPTED));
        log.info("Aceptación repetida sin efectos: invitationId={}, companyId={}, membershipStatus={}",
            invitation.getId(), companyId, membership.getStatus());
        return new AcceptedCompanyInvitation(invitation.getId(), membership.getId(), companyId, userId,
            membership.getRole(), membership.getStatus(), invitation.getStatus(), invitation.getAcceptedAt(), true);
    }

    private CompanyMembership saveMembership(CompanyMembership membership) {
        try {
            return memberships.saveAndFlush(membership);
        } catch (OptimisticLockingFailureException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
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
     * Flush explícito: una violación de unicidad ocurre aquí y se traduce, en lugar de aparecer en el commit. Este
     * flush también escribe el UPDATE pendiente de la invitación (Hibernate vacía todo el contexto), por eso se
     * traduce aquí también el conflicto de versión.
     */
    private CompanyMembership insertMembership(CompanyMembership membership) {
        try {
            return memberships.saveAndFlush(membership);
        } catch (OptimisticLockingFailureException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
        } catch (DataIntegrityViolationException e) {
            if (CompanyInvitationService.violates(e, CompanyMembership.COMPANY_USER_UNIQUE_CONSTRAINT)) {
                // Otra transacción creó la membresía de este usuario en la empresa entre la lectura y el INSERT.
                throw new ServiceException(ErrorCode.ALREADY_EXISTS, ALREADY_MEMBER);
            }
            throw e;
        }
    }

    private static void requireVerifiedActor(CurrentUserIdentity currentUser) {
        if (currentUser == null) {
            throw CommonErrors.authenticationRequired();
        }
        // CurrentUserResolver ya lo rechaza; se repite porque el servicio puede invocarse desde otro componente.
        if (!currentUser.emailVerified()) {
            throw CommonErrors.emailNotVerified();
        }
    }

    private static ServiceException invalidInvitation() {
        return new ServiceException(ErrorCode.PERMISSION_DENIED, INVALID_INVITATION);
    }

    private static ServiceException invalid(String message) {
        return new ServiceException(ErrorCode.INVALID_ARGUMENT, message);
    }
}
