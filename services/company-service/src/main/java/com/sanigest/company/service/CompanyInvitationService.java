package com.sanigest.company.service;

import com.sanigest.company.dtos.CompanyAccess;
import com.sanigest.company.config.InvitationProperties;
import com.sanigest.company.config.OutboxProperties;
import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;
import com.sanigest.company.entity.Company;
import com.sanigest.company.entity.CompanyInvitation;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.repository.CompanyInvitationRepository;
import com.sanigest.company.dtos.OutboxMessage;
import com.sanigest.company.repository.CompanyRepository;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.contract.company.event.CompanyInvitationCreatedEvent;
import com.sanigest.contract.company.event.InvitationEncryptionContext;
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
import com.sanigest.company.security.InvitationTokenEncryptionService;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.EmailNormalizer;

/**
 * Caso de uso: crear una invitación empresarial. Todo ocurre en una única transacción local de PostgreSQL
 * y sin llamadas remotas: la identidad del actor llega ya resuelta por {@code CurrentUserResolver}
 * (ver {@link CompanyInvitationFacade}).
 * <p>
 * Orden: validar la solicitud → autorizar (membresía activa + MEMBERS_INVITE en <b>esta</b> empresa) →
 * política de delegación → autoinvitación → invitación pendiente previa → token → persistir la invitación →
 * cifrar el token → registrar {@code company.invitation.created.v1} en el outbox. No se consulta nada de las
 * invitaciones antes de autorizar, y el token solo se genera cuando todo lo anterior pasó.
 * <p>
 * La invitación y su evento se guardan en la misma transacción: si falla cualquiera de los dos (o el cifrado,
 * o la serialización), se revierte todo, incluida la expiración de una invitación anterior. No crea usuarios
 * ni membresías, no habla con Kafka y no envía correos.
 */
@Service
public class CompanyInvitationService {

    static final String PENDING_EXISTS = "Ya existe una invitación pendiente para este correo en la empresa";
    static final String CONCURRENT_CHANGE = "La invitación fue modificada por otra operación; intente nuevamente";
    static final String SELF_INVITATION = "No puede invitarse a sí mismo";

    private static final Logger log = LoggerFactory.getLogger(CompanyInvitationService.class);

    private final CompanyRepository companies;
    private final CompanyInvitationRepository invitations;
    private final CompanyAuthorizationService authorization;
    private final CompanyRoleDelegationPolicy delegationPolicy;
    private final InvitationTokenGenerator tokenGenerator;
    private final InvitationProperties properties;
    private final InvitationTokenEncryptionService encryption;
    private final OutboxEventService outbox;
    private final OutboxProperties outboxProperties;
    private final Clock clock;

    public CompanyInvitationService(
        CompanyRepository companies,
        CompanyInvitationRepository invitations,
        CompanyAuthorizationService authorization,
        CompanyRoleDelegationPolicy delegationPolicy,
        InvitationTokenGenerator tokenGenerator,
        InvitationProperties properties,
        InvitationTokenEncryptionService encryption,
        OutboxEventService outbox,
        OutboxProperties outboxProperties,
        Clock clock
    ) {
        this.companies = companies;
        this.invitations = invitations;
        this.authorization = authorization;
        this.delegationPolicy = delegationPolicy;
        this.tokenGenerator = tokenGenerator;
        this.properties = properties;
        this.encryption = encryption;
        this.outbox = outbox;
        this.outboxProperties = outboxProperties;
        this.clock = clock;
    }

    /**
     * @param currentUser identidad resuelta y validada por {@code CurrentUserResolver}; nunca un dato del cliente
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

        // Una sola consulta: membresía ACTIVA en esta empresa + permiso. Devuelve el rol con el que se evalúa la delegación.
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

        var token = tokenGenerator.generate();
        var invitation = new CompanyInvitation(company, email, role, token.tokenHash(), currentUser.userId(), now,
            properties.expirationFrom(now));
        CompanyInvitation saved = insert(invitation);

        UUID eventId = appendCreatedEvent(saved, company, token.rawToken(), now);
        log.info("Invitación creada: invitationId={}, companyId={}, role={}, eventId={}",
            saved.getId(), company.getId(), role, eventId);
        return result(saved, company.getId());
    }

    /**
     * Registra {@code company.invitation.created.v1} con el token cifrado y vinculado (AAD) a los metadatos del
     * evento. El token original no sale de esta transacción salvo cifrado.
     */
    private UUID appendCreatedEvent(CompanyInvitation invitation, Company company, String rawToken, Instant now) {
        UUID eventId = UUID.randomUUID();
        var data = new CompanyInvitationCreatedEvent.Data(invitation.getId(), company.getId(), company.getName(),
            invitation.getEmail(), invitation.getRole().name(), invitation.getInvitedBy(), invitation.getExpiresAt());
        var protectedToken = encryption.encrypt(rawToken, InvitationEncryptionContext.forCreatedEvent(eventId, data));
        var event = CompanyInvitationCreatedEvent.of(eventId, now, data, protectedToken);
        String invitationId = invitation.getId().toString();
        outbox.append(new OutboxMessage(eventId, event.eventType(), event.eventVersion(), event.aggregateType(),
            invitationId, outboxProperties.topics().invitationDelivery(), invitationId, event));
        return eventId;
    }

    /** Pendiente vigente → conflicto. Pendiente vencida → EXPIRED, escrita antes del INSERT nuevo. */
    private void expireOrReject(CompanyInvitation pending, Instant now) {
        if (!pending.isExpired(now)) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, PENDING_EXISTS);
        }
        pending.markExpired(now);
        try {
            // Hibernate ejecuta los INSERT antes que los UPDATE al hacer flush: sin este flush, el INSERT de la
            // nueva invitación chocaría con el índice parcial que todavía ve la anterior como PENDING.
            invitations.saveAndFlush(pending);
        } catch (OptimisticLockingFailureException e) {
            // Otra transacción modificó la misma invitación (p. ej. otra creación concurrente que ya la expiró).
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, CONCURRENT_CHANGE);
        }
    }

    /**
     * Flush explícito para que una violación ocurra aquí y no al confirmar. Tras la excepción la transacción
     * queda marcada para rollback y no se vuelve a usar: solo se traduce el error y se propaga.
     */
    private CompanyInvitation insert(CompanyInvitation invitation) {
        try {
            return invitations.saveAndFlush(invitation);
        } catch (DataIntegrityViolationException e) {
            if (violates(e, CompanyInvitation.PENDING_EMAIL_UNIQUE_INDEX)) {
                // Otra solicitud concurrente creó la invitación pendiente entre la comprobación y el INSERT.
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
            throw new ServiceException(ErrorCode.UNAUTHENTICATED, "Se requiere autenticación");
        }
        // CurrentUserResolver ya lo rechaza; se repite por si el servicio se invoca desde otro componente interno.
        if (!currentUser.emailVerified()) {
            throw new ServiceException(ErrorCode.PERMISSION_DENIED, "Debe verificar su correo electrónico");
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
