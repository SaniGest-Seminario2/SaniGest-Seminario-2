package com.sanigest.company.service;

import com.sanigest.contract.company.event.CompanyInvitationClosedEvent;
import com.sanigest.company.dtos.DeclinedInvitation;

import com.sanigest.company.config.InvitationProperties;
import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.dtos.InvitationQuery;
import com.sanigest.company.dtos.InvitationView;
import com.sanigest.company.dtos.MyInvitationView;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.AuditAction;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.exceptions.InvitationStateException.Reason;
import com.sanigest.company.policy.MembershipManagementPolicy;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.EmailNormalizer;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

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
 * Ciclo de vida administrativo de invitaciones: consultar, revocar y reenviar, más la bandeja del destinatario.
 * Una transacción local por operación y sin llamadas remotas (el actor llega resuelto por
 * {@code CompanyManagementFacade}).
 * <p>
 * Concurrencia: revocar, reenviar y aceptar bloquean la misma fila de invitación ({@code FOR UPDATE}), así que se
 * serializan; la segunda operación ve el estado que dejó la primera:
 * <ul>
 *   <li>Revocar ⟂ aceptar: gana la primera; una invitación ACCEPTED nunca pasa a REVOKED, y una REVOKED no se acepta.</li>
 *   <li>Reenviar ⟂ aceptar: si gana el reenvío, el token que se intentaba aceptar ya no coincide; si gana la
 *       aceptación, el reenvío ve ACCEPTED y se rechaza.</li>
 *   <li>Reenviar ⟂ revocar / reenviar ⟂ reenviar: la segunda ve REVOKED o cae en la espera mínima.</li>
 * </ul>
 * La membresía del actor se lee con {@code FOR SHARE} para que la autorización no quede obsoleta antes de escribir.
 */
@Service
public class InvitationManagementService {

    static final String NOT_FOUND = "Invitación no encontrada";
    static final String CONCURRENT_CHANGE = "La invitación fue modificada por otra operación; intente nuevamente";
    static final String COOLDOWN = "Debe esperar antes de volver a enviar esta invitación";
    static final String MAX_RESENDS = "Se alcanzó el máximo de reenvíos; revoque la invitación y cree una nueva";
    static final int MAX_RECIPIENT_INVITATIONS = 100;

    private static final Logger log = LoggerFactory.getLogger(InvitationManagementService.class);

    private final CompanyInvitationRepository invitations;
    private final CompanyAuthorizationService authorization;
    private final MembershipManagementPolicy policy;
    private final InvitationTokenGenerator tokenGenerator;
    private final InvitationDeliveryOutbox deliveryOutbox;
    private final InvitationProperties properties;
    private final AuditTrail audit;
    private final Clock clock;

    public InvitationManagementService(CompanyInvitationRepository invitations,
            CompanyAuthorizationService authorization, MembershipManagementPolicy policy,
            InvitationTokenGenerator tokenGenerator, InvitationDeliveryOutbox deliveryOutbox,
            InvitationProperties properties, AuditTrail audit, Clock clock) {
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
            i -> InvitationView.of(i, companyId, now));
    }

    @Transactional(readOnly = true)
    public InvitationView get(Long companyId, UUID actorId, UUID invitationId) {
        authorization.requirePermission(companyId, actorId, CompanyPermission.INVITATIONS_READ);
        return invitations.findByCompanyIdAndId(companyId, Objects.requireNonNull(invitationId, "invitationId"))
            .map(i -> InvitationView.of(i, companyId, clock.instant()))
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
    }

    /**
     * PENDING vigente → REVOKED. Idempotente: si ya estaba REVOKED se devuelve su estado sin escribir ni auditar.
     * ACCEPTED o vencida ⇒ {@link InvitationStateException}. La fila nunca se borra.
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
        log.info("Invitación revocada: invitationId={}, companyId={}", invitation.getId(), companyId);
        return InvitationView.of(invitation, companyId, now);
    }

    /**
     * Rota el token de una invitación PENDING vigente, renueva su vigencia y registra un evento de entrega nuevo, todo
     * en esta transacción. Una invitación vencida no se reactiva (se crea otra). Sujeto a la espera mínima entre
     * envíos y al máximo de reenvíos: un doble clic o un reintento automático recibe RESOURCE_EXHAUSTED sin efectos,
     * de modo que no se generan correos duplicados.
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
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, COOLDOWN);
        }
        if (invitation.getResendCount() >= properties.maxResends()) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, MAX_RESENDS);
        }

        var token = tokenGenerator.generate();
        // La vigencia es la versión de entrega (uk_outbox_invitation_delivery, supersesión en Notification Service):
        // debe crecer en cada reenvío aunque se haya acortado el TTL configurado desde el envío anterior.
        Instant renewed = properties.expirationFrom(now);
        if (!renewed.isAfter(invitation.getExpiresAt())) {
            renewed = invitation.getExpiresAt().plusMillis(1);
        }
        invitation.rotateToken(token.tokenHash(), now, renewed);
        save(invitation);
        UUID eventId = deliveryOutbox.append(invitation, invitation.getCompany(), token.rawToken(), now);
        audit.record(AuditAction.INVITATION_RESENT, actorId, companyId, null, "INVITATION", invitation.getId(),
            "resendCount=" + invitation.getResendCount() + ",eventId=" + eventId);
        log.info("Invitación reenviada: invitationId={}, companyId={}, resendCount={}, eventId={}",
            invitation.getId(), companyId, invitation.getResendCount(), eventId);
        return InvitationView.of(invitation, companyId, now);
    }

    /**
     * El destinatario rechaza una invitación PENDING vigente: pasa a DECLINED (terminal), sin membresía, y ya no puede
     * aceptarse, revocarse ni reenviarse. No exige el token: la autorización es el correo verificado <b>vigente</b> del
     * actor (JWT contrastado con User Service), que debe coincidir con el de la invitación. Una invitación inexistente o
     * de otro destinatario da el mismo error que en la aceptación, para no revelar nada.
     * <p>
     * La fila se bloquea ({@code FOR UPDATE}) igual que al aceptar, revocar y reenviar: esas operaciones se serializan y
     * la que llegue después ve el estado terminal. Repetir el rechazo del mismo destinatario devuelve el resultado sin
     * escribir ni auditar.
     */
    @Transactional
    public DeclinedInvitation decline(UUID invitationId, CurrentUserIdentity recipient) {
        Objects.requireNonNull(recipient, "recipient");
        if (!recipient.emailVerified()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "Debe verificar su correo electrónico");
        }
        CompanyInvitation invitation = invitations.findByIdForUpdate(Objects.requireNonNull(invitationId, "invitationId"))
            .filter(i -> i.getEmail().equals(EmailNormalizer.canonical(recipient.email())))
            .orElseThrow(() -> new ServiceException(ErrorCode.PERMISSION_DENIED, AcceptInvitationService.INVALID_INVITATION));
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
        log.info("Invitación rechazada por el destinatario: invitationId={}, companyId={}", invitation.getId(), companyId);
        return new DeclinedInvitation(invitation.getId(), companyId, invitation.getStatus(), invitation.getDeclinedAt(),
            false);
    }

    /**
     * Invitaciones PENDING vigentes para el correo verificado del destinatario, en todas las empresas. La coincidencia
     * por correo solo sirve para mostrarlas: aceptar sigue exigiendo el token secreto del enlace y la identidad.
     *
     * @param recipient identidad resuelta con el correo del JWT ya contrastado con User Service
     */
    @Transactional(readOnly = true)
    public List<MyInvitationView> listForRecipient(CurrentUserIdentity recipient) {
        Objects.requireNonNull(recipient, "recipient");
        if (!recipient.emailVerified()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "Debe verificar su correo electrónico");
        }
        String email = EmailNormalizer.canonical(recipient.email());
        return invitations.findPendingForRecipient(email, clock.instant(), PageRequest.of(0, MAX_RECIPIENT_INVITATIONS))
            .stream()
            .map(i -> new MyInvitationView(i.getId(), i.getCompany().getId(), i.getCompany().getName(), i.getRole(),
                i.getCreatedAt(), i.getExpiresAt()))
            .toList();
    }

    private CompanyInvitation lockInvitation(Long companyId, UUID invitationId) {
        return invitations.findByCompanyIdAndIdForUpdate(companyId, Objects.requireNonNull(invitationId, "invitationId"))
            .orElseThrow(() -> new ServiceException(ErrorCode.NOT_FOUND, NOT_FOUND));
    }

    private void save(CompanyInvitation invitation) {
        try {
            invitations.saveAndFlush(invitation);
        } catch (OptimisticLockingFailureException e) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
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
