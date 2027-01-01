package com.sanigest.company.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.company.dtos.command.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.view.AcceptedCompanyInvitation;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.security.InvitationTokenGenerator;
import com.sanigest.company.utils.text.EmailNormalizer;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Translation between the Protobuf invitation contract and the internal model. Explicit mappings (without
 * {@code ordinal()} or {@code valueOf} between enums with different names).
 * <p>
 * It only validates the request's form (required fields, email format, recognized enum). It does not authorize,
 * or query the database or other services: OWNER is accepted here and {@code CompanyInvitationService} rejects
 * it, which is the business rule.
 */
@Component
public class CompanyInvitationGrpcMapper {

    /**
     * @throws ServiceException INVALID_ARGUMENT with the {@code campo: mensaje; ...} detail of all the problems
     */
    public CreateCompanyInvitationCommand toCommand(CreateInvitationRequest request) {
        if (request == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "invitationRequestRequired");
        }
        Map<String, String> errors = new TreeMap<>();
        if (request.getCompanyId() <= 0) {
            errors.put("companyId", "positiveId");
        }
        String email = request.getEmail();
        if (email.isBlank()) {
            errors.put("email", "required");
        } else {
            try {
                EmailNormalizer.normalize(email);
            } catch (ServiceException exception) {
                errors.put("email", exception.getMessage());
            }
        }
        CompanyRole role = null;
        switch (request.getRole()) {
            case COMPANY_ROLE_UNSPECIFIED -> errors.put("role", "required");
            case UNRECOGNIZED -> errors.put("role", "invalidValue");
            default -> role = toDomain(request.getRole());
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
                .map(entry -> entry.getKey() + ": " + entry.getValue()).collect(Collectors.joining("; ")));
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
     * Validates the form of {@code AcceptInvitation}: {@code invitationId} a canonical UUID and, if it comes,
     * {@code token} with {@link InvitationTokenGenerator}'s format. The token is copied as is (without trimming or
     * changing case). The messages never include the received values. It does not check the token against its hash:
     * that belongs to the service.
     *
     * @throws ServiceException INVALID_ARGUMENT with the {@code campo: mensaje; ...} detail
     */
    public AcceptCompanyInvitationCommand toCommand(AcceptInvitationRequest request) {
        if (request == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "acceptRequestRequired");
        }
        Map<String, String> errors = new TreeMap<>();
        UUID invitationId = null;
        if (request.getInvitationId().isEmpty()) {
            errors.put("invitationId", "required");
        } else {
            invitationId = parseCanonicalUuid(request.getInvitationId());
            if (invitationId == null) {
                errors.put("invitationId", "invalidUuid");
            }
        }
        String token = request.hasToken() ? request.getToken() : null;
        if (token != null && !InvitationTokenGenerator.isWellFormedToken(token)) {
            errors.put("token", "invalidFormat");
        }
        if (!errors.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
                .map(entry -> entry.getKey() + ": " + entry.getValue()).collect(Collectors.joining("; ")));
        }
        return new AcceptCompanyInvitationCommand(invitationId, token);
    }

    /** Metadata only: the internal result does not contain the token and neither does the response. */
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

    /** {@code UUID.fromString} accepts abbreviated forms; the canonical 36-character form is required. */
    private static UUID parseCanonicalUuid(String value) {
        if (value.length() != 36) {
            return null;
        }
        try {
            UUID uuid = UUID.fromString(value);
            return uuid.toString().equalsIgnoreCase(value) ? uuid : null;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** @throws IllegalArgumentException for UNSPECIFIED or UNRECOGNIZED, which have no domain equivalent */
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
            case COMPANY_ROLE_UNSPECIFIED, UNRECOGNIZED -> throw new IllegalArgumentException("Unknown role");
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
