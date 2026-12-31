package com.sanigest.company.mappers;

import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toProto;
import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toTimestamp;

import com.sanigest.company.dtos.DeclinedInvitation;
import com.sanigest.company.dtos.EffectivePermissions;
import com.sanigest.company.dtos.InvitationQuery;
import com.sanigest.company.dtos.InvitationView;
import com.sanigest.company.dtos.MemberProfile;
import com.sanigest.company.dtos.MemberQuery;
import com.sanigest.company.dtos.MemberView;
import com.sanigest.company.dtos.MembershipView;
import com.sanigest.company.dtos.MonthClosing;
import com.sanigest.company.dtos.MyCompanyView;
import com.sanigest.company.dtos.MyInvitationView;
import com.sanigest.company.dtos.OwnershipTransfer;
import com.sanigest.company.dtos.PageQuery;
import com.sanigest.company.dtos.PageResult;
import com.sanigest.company.dtos.PermissionCheck;
import com.sanigest.company.dtos.TaxFilings;
import com.sanigest.company.entity.Company;
import com.sanigest.company.enums.CompanyPermission;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.enums.MembershipStatus;
import com.sanigest.company.enums.TaxForm;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Translation of the management operations between Protobuf and the internal model. It only validates the form
 * (positive ids, canonical UUIDs, recognized enums, bounded pagination) and accumulates all the problems as
 * {@code campo: mensaje}.
 * It never includes the received values in the messages or authorizes anything.
 */
@Component
public class CompanyManagementGrpcMapper {

    // ---------------------------------------------------------------- requests

    public Long companyId(long companyId) {
        var errors = new Errors();
        errors.companyId(companyId);
        errors.throwIfAny();
        return companyId;
    }

    public UUID invitationId(long companyId, String invitationId, Errors errors) {
        errors.companyId(companyId);
        return errors.uuid("invitationId", invitationId);
    }

    /** Invitation without a company in the route (the recipient's operations, such as declining it). */
    public UUID invitationId(String invitationId) {
        var errors = new Errors();
        UUID id = errors.uuid("invitationId", invitationId);
        errors.throwIfAny();
        return id;
    }

    public Target member(long companyId, String userId) {
        var errors = new Errors();
        errors.companyId(companyId);
        UUID id = errors.uuid("userId", userId);
        errors.throwIfAny();
        return new Target(companyId, id);
    }

    public Target invitation(long companyId, String invitationId) {
        var errors = new Errors();
        UUID id = invitationId(companyId, invitationId, errors);
        errors.throwIfAny();
        return new Target(companyId, id);
    }

    public RoleChange roleChange(UpdateMemberRoleRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        UUID userId = errors.uuid("userId", request.getUserId());
        CompanyRole role = errors.requiredRole(request.getRole());
        errors.throwIfAny();
        return new RoleChange(request.getCompanyId(), userId, role);
    }

    public Target transfer(TransferOwnershipRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        UUID id = errors.uuid("newOwnerUserId", request.getNewOwnerUserId());
        errors.throwIfAny();
        return new Target(request.getCompanyId(), id);
    }

    public PermissionsQuery permissions(CheckPermissionsRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        var permissions = new ArrayList<CompanyPermission>();
        if (request.getPermissionsCount() == 0 || request.getPermissionsCount() > 50) {
            errors.put("permissions", "Debe indicar entre 1 y 50 permisos");
        } else {
            for (String name : request.getPermissionsList()) {
                try {
                    permissions.add(CompanyPermission.valueOf(name));
                } catch (IllegalArgumentException e) {
                    errors.put("permissions", "contiene un permiso desconocido");
                }
            }
        }
        errors.throwIfAny();
        return new PermissionsQuery(request.getCompanyId(), List.copyOf(permissions));
    }

    public MonthRequest close(CloseMonthRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.month(request.getMonth());
        errors.throwIfAny();
        return new MonthRequest(request.getCompanyId(), month, null);
    }

    public MonthRequest reopen(ReopenMonthRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.month(request.getMonth());
        String reason = request.getReason().strip();
        if (reason.isEmpty()) {
            errors.put("reason", "Es obligatorio");
        } else if (reason.length() < 5 || reason.length() > 300) {
            errors.put("reason", "Debe tener entre 5 y 300 caracteres");
        } else if (reason.chars().anyMatch(Character::isISOControl)) {
            errors.put("reason", "Contiene caracteres no permitidos");
        }
        errors.throwIfAny();
        return new MonthRequest(request.getCompanyId(), month, reason);
    }

    public MonthClosingResponse toResponse(MonthClosing closing) {
        var builder = MonthClosingResponse.newBuilder().setCompanyId(closing.companyId())
            .setLastClosableMonth(closing.lastClosableMonth().toString());
        if (closing.closedThrough() != null) builder.setClosedThrough(closing.closedThrough().toString());
        closing.events().forEach(e -> {
            var event = MonthClosingEvent.newBuilder().setClosed(e.closed()).setMonth(e.month().toString())
                .setOccurredAt(toTimestamp(e.occurredAt()));
            if (e.reason() != null) event.setReason(e.reason());
            if (e.actorName() != null) event.setActorName(e.actorName());
            builder.addEvents(event);
        });
        return builder.build();
    }

    public FilingRequest filing(GetTaxFilingsRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.month(request.getMonth());
        errors.throwIfAny();
        return new FilingRequest(request.getCompanyId(), month, null, null);
    }

    public FilingRequest filing(MarkTaxFilingRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.month(request.getMonth());
        TaxForm form = errors.taxForm(request.getForm());
        LocalDate filedOn = errors.date("filedOn", request.getFiledOn());
        errors.throwIfAny();
        return new FilingRequest(request.getCompanyId(), month, form, filedOn);
    }

    public FilingRequest filing(UndoTaxFilingRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.month(request.getMonth());
        TaxForm form = errors.taxForm(request.getForm());
        errors.throwIfAny();
        return new FilingRequest(request.getCompanyId(), month, form, null);
    }

    public TaxFilingsResponse toResponse(TaxFilings filings) {
        return TaxFilingsResponse.newBuilder().setCompanyId(filings.companyId()).setMonth(filings.month().toString())
            .addAllFilings(filings.filings().stream().map(CompanyManagementGrpcMapper::toEvent).toList())
            .addAllEvents(filings.events().stream().map(CompanyManagementGrpcMapper::toEvent).toList()).build();
    }

    private static TaxFilingEvent toEvent(TaxFilings.Event e) {
        var event = TaxFilingEvent.newBuilder().setForm(e.form().code()).setFiled(e.filedOn() != null)
            .setOccurredAt(toTimestamp(e.occurredAt()));
        if (e.filedOn() != null) event.setFiledOn(e.filedOn().toString());
        if (e.actorName() != null) event.setActorName(e.actorName());
        return event.build();
    }

    public InvitationQuery invitationQuery(ListInvitationsRequest request, Errors errors) {
        errors.companyId(request.getCompanyId());
        PageQuery page = errors.page(request.getPage(), request.getSize());
        InvitationStatus status = switch (request.getStatus()) {
            case INVITATION_STATUS_UNSPECIFIED -> null;
            case INVITATION_STATUS_PENDING -> InvitationStatus.PENDING;
            case INVITATION_STATUS_ACCEPTED -> InvitationStatus.ACCEPTED;
            case INVITATION_STATUS_EXPIRED -> InvitationStatus.EXPIRED;
            case INVITATION_STATUS_REVOKED -> InvitationStatus.REVOKED;
            case INVITATION_STATUS_DECLINED -> InvitationStatus.DECLINED;
            case UNRECOGNIZED -> { errors.put("status", "valor inválido"); yield null; }
        };
        CompanyRole role = errors.optionalRole(request.getRole());
        InvitationQuery.Sort sort = switch (request.getSort()) {
            case INVITATION_SORT_UNSPECIFIED, INVITATION_SORT_CREATED_AT_DESC -> InvitationQuery.Sort.CREATED_AT_DESC;
            case INVITATION_SORT_CREATED_AT_ASC -> InvitationQuery.Sort.CREATED_AT_ASC;
            case INVITATION_SORT_EXPIRES_AT_ASC -> InvitationQuery.Sort.EXPIRES_AT_ASC;
            case INVITATION_SORT_EXPIRES_AT_DESC -> InvitationQuery.Sort.EXPIRES_AT_DESC;
            case UNRECOGNIZED -> { errors.put("sort", "valor inválido"); yield null; }
        };
        String email = request.getEmail().isBlank() ? null : request.getEmail();
        if (email != null && email.length() > 254) {
            errors.put("email", "Demasiado largo");
        }
        return new InvitationQuery(page, status, role, email, sort);
    }

    public InvitationQuery invitationQuery(ListInvitationsRequest request) {
        var errors = new Errors();
        var query = invitationQuery(request, errors);
        errors.throwIfAny();
        return query;
    }

    public MemberQuery memberQuery(ListMembersRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        PageQuery page = errors.page(request.getPage(), request.getSize());
        MembershipStatus status = switch (request.getStatus()) {
            case MEMBERSHIP_STATUS_UNSPECIFIED -> null;
            case MEMBERSHIP_STATUS_ACTIVE -> MembershipStatus.ACTIVE;
            case MEMBERSHIP_STATUS_SUSPENDED -> MembershipStatus.SUSPENDED;
            case MEMBERSHIP_STATUS_INACTIVE -> MembershipStatus.INACTIVE;
            case UNRECOGNIZED -> { errors.put("status", "valor inválido"); yield null; }
        };
        CompanyRole role = errors.optionalRole(request.getRole());
        if (request.getQuery().strip().length() > MemberQuery.MAX_TEXT_LENGTH) {
            errors.put("q", "No debe superar " + MemberQuery.MAX_TEXT_LENGTH + " caracteres");
        }
        errors.throwIfAny();
        return new MemberQuery(page, status, role, request.getQuery());
    }

    // ---------------------------------------------------------------- responses

    public CompanyResponse toResponse(Company company) {
        return CompanyResponse.newBuilder().setId(company.getId()).setName(company.getName())
            .setLegalName(company.getLegalName()).setTaxId(company.getTaxId())
            .setCompanyType(company.getCompanyType().name())
            .setEconomicActivity(company.getEconomicActivity().name()).setEmail(company.getEmail())
            .setProvince(company.getProvince()).setMunicipality(company.getMunicipality())
            .setCurrency(company.getCurrency()).setAddress(company.getAddress())
            .setOwnerId(company.getOwnerId()).build();
    }

    public ListMyCompaniesResponse toResponse(List<MyCompanyView> companies) {
        var builder = ListMyCompaniesResponse.newBuilder();
        for (var c : companies) {
            builder.addCompanies(MyCompany.newBuilder().setCompanyId(c.companyId()).setCompanyName(c.companyName())
                .setMembershipId(c.membershipId().toString()).setRole(toProto(c.role()))
                .setMembershipStatus(toProto(c.membershipStatus())).setJoinedAt(toTimestamp(c.joinedAt())));
        }
        return builder.build();
    }

    public MembershipResponse toResponse(MembershipView m) {
        return MembershipResponse.newBuilder().setMembershipId(m.membershipId().toString()).setCompanyId(m.companyId())
            .setUserId(m.userId().toString()).setRole(toProto(m.role())).setStatus(toProto(m.status()))
            .setJoinedAt(toTimestamp(m.joinedAt())).setUpdatedAt(toTimestamp(m.updatedAt())).build();
    }

    /** Membership plus profile; without a profile (User Service did not respond or the user does not exist) the fields are absent. */
    public MembershipResponse toResponse(MemberView member) {
        MembershipResponse base = toResponse(member.membership());
        MemberProfile profile = member.profile();
        if (profile == null) return base;
        return base.toBuilder().setFirstName(profile.firstName()).setLastName(profile.lastName())
            .setEmail(profile.email()).build();
    }

    public EffectivePermissionsResponse toResponse(EffectivePermissions p) {
        return EffectivePermissionsResponse.newBuilder().setCompanyId(p.companyId())
            .setMembershipId(p.membershipId().toString()).setRole(toProto(p.role()))
            .addAllPermissions(p.permissions().stream().map(Enum::name).toList())
            .setReadOnly(p.readOnly()).build();
    }

    public CheckPermissionsResponse toResponse(PermissionCheck check) {
        var builder = CheckPermissionsResponse.newBuilder().setAllowed(check.allowed())
            .setMaxInvoicesPerMonth(check.invoicesPerMonth()).setAllowNegativeStock(check.allowNegativeStock());
        if (check.role() != null) {
            builder.setRole(toProto(check.role()));
        }
        if (check.closedThrough() != null) builder.setClosedThrough(check.closedThrough().toString());
        check.decisions().forEach((permission, allowed) -> builder.addDecisions(
            PermissionDecision.newBuilder().setPermission(permission.name()).setAllowed(allowed)));
        return builder.build();
    }

    public CompanyInvitationResponse toResponse(InvitationView i) {
        var builder = CompanyInvitationResponse.newBuilder()
            .setId(i.invitationId().toString()).setCompanyId(i.companyId()).setEmail(i.email())
            .setRole(toProto(i.role())).setStatus(toProto(i.status())).setInvitedBy(i.invitedBy().toString())
            .setCreatedAt(toTimestamp(i.createdAt())).setExpiresAt(toTimestamp(i.expiresAt()))
            .setUpdatedAt(toTimestamp(i.updatedAt())).setResendCount(i.resendCount())
            .setLastSentAt(toTimestamp(i.lastSentAt()));
        if (i.acceptedAt() != null) builder.setAcceptedAt(toTimestamp(i.acceptedAt()));
        if (i.acceptedBy() != null) builder.setAcceptedBy(i.acceptedBy().toString());
        if (i.revokedAt() != null) builder.setRevokedAt(toTimestamp(i.revokedAt()));
        if (i.revokedBy() != null) builder.setRevokedBy(i.revokedBy().toString());
        if (i.declinedAt() != null) builder.setDeclinedAt(toTimestamp(i.declinedAt()));
        if (i.declinedBy() != null) builder.setDeclinedBy(i.declinedBy().toString());
        return builder.build();
    }

    public DeclineInvitationResponse toResponse(DeclinedInvitation d) {
        return DeclineInvitationResponse.newBuilder().setInvitationId(d.invitationId().toString())
            .setCompanyId(d.companyId()).setInvitationStatus(toProto(d.status()))
            .setDeclinedAt(toTimestamp(d.declinedAt())).build();
    }

    public ListInvitationsResponse toInvitationsResponse(PageResult<InvitationView> page) {
        return ListInvitationsResponse.newBuilder()
            .addAllInvitations(page.items().stream().map(this::toResponse).toList())
            .setPage(pageInfo(page)).build();
    }

    public ListMembersResponse toMembersResponse(PageResult<MemberView> page) {
        return ListMembersResponse.newBuilder()
            .addAllMembers(page.items().stream().map(this::toResponse).toList())
            .setPage(pageInfo(page)).build();
    }

    public ListMyInvitationsResponse toMyInvitationsResponse(List<MyInvitationView> invitations) {
        var builder = ListMyInvitationsResponse.newBuilder();
        for (var i : invitations) {
            builder.addInvitations(MyInvitation.newBuilder().setInvitationId(i.invitationId().toString())
                .setCompanyId(i.companyId()).setCompanyName(i.companyName()).setRole(toProto(i.role()))
                .setCreatedAt(toTimestamp(i.createdAt())).setExpiresAt(toTimestamp(i.expiresAt())));
        }
        return builder.build();
    }

    public TransferOwnershipResponse toResponse(OwnershipTransfer transfer) {
        return TransferOwnershipResponse.newBuilder().setCompanyId(transfer.companyId())
            .setPreviousOwner(toResponse(transfer.previousOwner())).setNewOwner(toResponse(transfer.newOwner()))
            .build();
    }

    private static PageInfo pageInfo(PageResult<?> page) {
        return PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
            .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()).build();
    }

    // ---------------------------------------------------------------- auxiliary types

    public record Target(Long companyId, UUID id) {}

    public record RoleChange(Long companyId, UUID userId, CompanyRole role) {}

    public record PermissionsQuery(Long companyId, List<CompanyPermission> permissions) {}

    /** {@code reason}: only when reopening. */
    public record MonthRequest(Long companyId, YearMonth month, String reason) {}

    /** {@code form} and {@code filedOn}: only the ones the operation asks for. */
    public record FilingRequest(Long companyId, YearMonth month, TaxForm form, LocalDate filedOn) {}

    /** Accumulates form errors, sorted by field, and throws them together as INVALID_ARGUMENT. */
    public static final class Errors {
        private static final Pattern MONTH = Pattern.compile("20\\d{2}-(0[1-9]|1[0-2])");

        private final Map<String, String> errors = new TreeMap<>();

        void put(String field, String message) {
            errors.putIfAbsent(field, message);
        }

        void companyId(long companyId) {
            if (companyId <= 0) {
                put("companyId", "Debe ser un identificador positivo");
            }
        }

        UUID uuid(String field, String value) {
            if (value == null || value.isEmpty()) {
                put(field, "Es obligatorio");
                return null;
            }
            UUID parsed = parseCanonicalUuid(value);
            if (parsed == null) {
                put(field, "Debe ser un UUID válido");
            }
            return parsed;
        }

        YearMonth month(String value) {
            if (value.isEmpty()) {
                put("month", "Es obligatorio");
            } else if (!MONTH.matcher(value).matches()) {
                put("month", "Debe ser un mes AAAA-MM");
            } else {
                return YearMonth.parse(value);
            }
            return null;
        }

        TaxForm taxForm(String value) {
            try {
                return TaxForm.ofCode(value);
            } catch (IllegalArgumentException e) {
                put("form", value.isEmpty() ? "Es obligatorio" : "Debe ser 606, 607, 608 o IT1");
                return null;
            }
        }

        LocalDate date(String field, String value) {
            if (value.isEmpty()) {
                put(field, "Es obligatorio");
                return null;
            }
            try {
                return LocalDate.parse(value);
            } catch (DateTimeException e) {
                put(field, "Debe ser una fecha AAAA-MM-DD");
                return null;
            }
        }

        CompanyRole requiredRole(com.sanigest.contract.company.v1.CompanyRole role) {
            return switch (role) {
                case COMPANY_ROLE_UNSPECIFIED -> { put("role", "Es obligatorio"); yield null; }
                case UNRECOGNIZED -> { put("role", "valor inválido"); yield null; }
                default -> CompanyInvitationGrpcMapper.toDomain(role);
            };
        }

        CompanyRole optionalRole(com.sanigest.contract.company.v1.CompanyRole role) {
            return switch (role) {
                case COMPANY_ROLE_UNSPECIFIED -> null;
                case UNRECOGNIZED -> { put("role", "valor inválido"); yield null; }
                default -> CompanyInvitationGrpcMapper.toDomain(role);
            };
        }

        PageQuery page(int page, int size) {
            if (page < 0 || page > PageQuery.MAX_PAGE) {
                put("page", "Debe estar entre 0 y " + PageQuery.MAX_PAGE);
            }
            if (size < 0 || size > PageQuery.MAX_SIZE) {
                put("size", "Debe estar entre 1 y " + PageQuery.MAX_SIZE);
            }
            return errors.containsKey("page") || errors.containsKey("size") ? null : PageQuery.of(page, size);
        }

        public void throwIfAny() {
            if (!errors.isEmpty()) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
                    .map(e -> e.getKey() + ": " + e.getValue()).collect(Collectors.joining("; ")));
            }
        }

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
    }
}
