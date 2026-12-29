package com.sanigest.company.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.company.dtos.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.AcceptedCompanyInvitation;
import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.EmailNormalizer;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Traducción entre el contrato Protobuf de invitaciones y el modelo interno. Mapeos explícitos (sin
 * {@code ordinal()} ni {@code valueOf} entre enums de nombres distintos).
 * <p>
 * Solo valida la forma de la solicitud (campos obligatorios, formato del correo, enum reconocido). No autoriza,
 * no consulta la base de datos ni otros servicios: OWNER se acepta aquí y lo rechaza
 * {@code CompanyInvitationService}, que es la regla de negocio.
 */
@Component
public class CompanyInvitationGrpcMapper {

    /**
     * @throws ServiceException INVALID_ARGUMENT con el detalle {@code campo: mensaje; ...} de todos los problemas
     */
    public CreateCompanyInvitationCommand toCommand(CreateInvitationRequest request) {
        if (request == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "La solicitud de invitación es obligatoria");
        }
        Map<String, String> errors = new TreeMap<>();
        if (request.getCompanyId() <= 0) {
            errors.put("companyId", "Debe ser un identificador positivo");
        }
        String email = request.getEmail();
        if (email.isBlank()) {
            errors.put("email", "Es obligatorio");
        } else {
            try {
                EmailNormalizer.normalize(email);
            } catch (ServiceException e) {
                errors.put("email", e.getMessage());
            }
        }
        CompanyRole role = null;
        switch (request.getRole()) {
            case COMPANY_ROLE_UNSPECIFIED -> errors.put("role", "Es obligatorio");
            case UNRECOGNIZED -> errors.put("role", "valor inválido");
            default -> role = toDomain(request.getRole());
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining("; ")));
        }
        return new CreateCompanyInvitationCommand(request.getCompanyId(), email, role);
    }

    public CompanyInvitationResponse toResponse(CreatedCompanyInvitation invitation) {
        Objects.requireNonNull(invitation, "invitation");
        return CompanyInvitationResponse.newBuilder()
            .setId(invitation.invitationId().toString())
            .setCompanyId(invitation.companyId())
            .setEmail(invitation.email())
            .setRole(toProto(invitation.role()))
            .setStatus(toProto(invitation.status()))
            .setInvitedBy(invitation.invitedBy().toString())
            .setCreatedAt(toTimestamp(invitation.createdAt()))
            .setExpiresAt(toTimestamp(invitation.expiresAt()))
            .build();
    }

    /**
     * Valida la forma de {@code AcceptInvitation}: {@code invitationId} UUID canónico y, si viene, {@code token} con el
     * formato de {@link InvitationTokenGenerator}. El token se copia tal cual (sin recortar ni cambiar mayúsculas). Los
     * mensajes nunca incluyen los valores recibidos. No comprueba el token contra su hash: eso es del servicio.
     *
     * @throws ServiceException INVALID_ARGUMENT con el detalle {@code campo: mensaje; ...}
     */
    public AcceptCompanyInvitationCommand toCommand(AcceptInvitationRequest request) {
        if (request == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "La solicitud de aceptación es obligatoria");
        }
        Map<String, String> errors = new TreeMap<>();
        UUID invitationId = null;
        if (request.getInvitationId().isEmpty()) {
            errors.put("invitationId", "Es obligatorio");
        } else {
            invitationId = parseCanonicalUuid(request.getInvitationId());
            if (invitationId == null) {
                errors.put("invitationId", "Debe ser un UUID válido");
            }
        }
        String token = request.hasToken() ? request.getToken() : null;
        if (token != null && !InvitationTokenGenerator.isWellFormedToken(token)) {
            errors.put("token", "formato inválido");
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
                .map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining("; ")));
        }
        return new AcceptCompanyInvitationCommand(invitationId, token);
    }

    /** Solo metadatos: el resultado interno no contiene el token y la respuesta tampoco. */
    public AcceptInvitationResponse toResponse(AcceptedCompanyInvitation accepted) {
        Objects.requireNonNull(accepted, "accepted");
        return AcceptInvitationResponse.newBuilder()
            .setInvitationId(accepted.invitationId().toString())
            .setMembershipId(accepted.membershipId().toString())
            .setCompanyId(accepted.companyId())
            .setUserId(accepted.userId().toString())
            .setRole(toProto(accepted.role()))
            .setMembershipStatus(toProto(accepted.membershipStatus()))
            .setInvitationStatus(toProto(accepted.invitationStatus()))
            .setAcceptedAt(toTimestamp(accepted.acceptedAt()))
            .build();
    }

    /** {@code UUID.fromString} acepta formas abreviadas; se exige la forma canónica de 36 caracteres. */
    private static UUID parseCanonicalUuid(String value) {
        if (value.length() != 36) {
            return null;
        }
        try {
            UUID uuid = UUID.fromString(value);
            return uuid.toString().equalsIgnoreCase(value) ? uuid : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /** @throws IllegalArgumentException para UNSPECIFIED o UNRECOGNIZED, que no tienen equivalente de dominio */
    public static CompanyRole toDomain(com.sanigest.contract.company.v1.CompanyRole role) {
        return switch (role) {
            case COMPANY_ROLE_OWNER -> CompanyRole.OWNER;
            case COMPANY_ROLE_ADMIN -> CompanyRole.ADMIN;
            case COMPANY_ROLE_BILLER -> CompanyRole.BILLER;
            case COMPANY_ROLE_CASHIER -> CompanyRole.CASHIER;
            case COMPANY_ROLE_SELLER -> CompanyRole.SELLER;
            case COMPANY_ROLE_PURCHASING_MANAGER -> CompanyRole.PURCHASING_MANAGER;
            case COMPANY_ROLE_ACCOUNTANT -> CompanyRole.ACCOUNTANT;
            case COMPANY_ROLE_VIEWER -> CompanyRole.VIEWER;
            case COMPANY_ROLE_UNSPECIFIED, UNRECOGNIZED -> throw new IllegalArgumentException("Rol no reconocido");
        };
    }

    public static com.sanigest.contract.company.v1.CompanyRole toProto(CompanyRole role) {
        return switch (Objects.requireNonNull(role, "role")) {
            case OWNER -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_OWNER;
            case ADMIN -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ADMIN;
            case BILLER -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_BILLER;
            case CASHIER -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_CASHIER;
            case SELLER -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_SELLER;
            case PURCHASING_MANAGER -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_PURCHASING_MANAGER;
            case ACCOUNTANT -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT;
            case VIEWER -> com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER;
        };
    }

    public static com.sanigest.contract.company.v1.InvitationStatus toProto(InvitationStatus status) {
        return switch (Objects.requireNonNull(status, "status")) {
            case PENDING -> com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_PENDING;
            case ACCEPTED -> com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_ACCEPTED;
            case EXPIRED -> com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_EXPIRED;
            case REVOKED -> com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_REVOKED;
            case DECLINED -> com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_DECLINED;
        };
    }

    public static com.sanigest.contract.company.v1.MembershipStatus toProto(MembershipStatus status) {
        return switch (Objects.requireNonNull(status, "status")) {
            case ACTIVE -> com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_ACTIVE;
            case SUSPENDED -> com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED;
            case INACTIVE -> com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_INACTIVE;
        };
    }

    static Timestamp toTimestamp(Instant instant) {
        Objects.requireNonNull(instant, "instant");
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
