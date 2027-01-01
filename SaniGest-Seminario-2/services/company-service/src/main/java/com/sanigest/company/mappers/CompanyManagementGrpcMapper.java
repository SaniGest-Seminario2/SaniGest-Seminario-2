package com.sanigest.company.mappers;

import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toProto;
import static com.sanigest.company.mappers.CompanyInvitationGrpcMapper.toTimestamp;

import com.sanigest.company.dtos.integration.MemberProfile;
import com.sanigest.company.dtos.query.InvitationQuery;
import com.sanigest.company.dtos.query.MemberQuery;
import com.sanigest.company.dtos.query.PageQuery;
import com.sanigest.company.dtos.view.DeclinedInvitation;
import com.sanigest.company.dtos.view.EffectivePermissions;
import com.sanigest.company.dtos.view.InvitationView;
import com.sanigest.company.dtos.view.MemberView;
import com.sanigest.company.dtos.view.MembershipView;
import com.sanigest.company.dtos.view.MonthClosing;
import com.sanigest.company.dtos.view.MyCompanyView;
import com.sanigest.company.dtos.view.MyInvitationView;
import com.sanigest.company.dtos.view.OwnershipTransfer;
import com.sanigest.company.dtos.view.PermissionCheck;
import com.sanigest.company.dtos.view.TaxFilings;
import com.sanigest.company.entity.Company;
import com.sanigest.company.enums.permission.CompanyPermission;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.enums.type.TaxForm;
import com.sanigest.contract.company.v1.*;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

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
        return errors.parseUuid("invitationId", invitationId);
    }

    /** Invitation without a company in the route (the recipient's operations, such as declining it). */
    public UUID invitationId(String invitationId) {
        var errors = new Errors();
        UUID id = errors.parseUuid("invitationId", invitationId);
        errors.throwIfAny();
        return id;
    }

    public Target parseMember(long companyId, String userId) {
        var errors = new Errors();
        errors.companyId(companyId);
        UUID id = errors.parseUuid("userId", userId);
        errors.throwIfAny();
        return new Target(companyId, id);
    }

    public Target parseInvitation(long companyId, String invitationId) {
        var errors = new Errors();
        UUID id = invitationId(companyId, invitationId, errors);
        errors.throwIfAny();
        return new Target(companyId, id);
    }

    public RoleChange roleChange(UpdateMemberRoleRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        UUID userId = errors.parseUuid("userId", request.getUserId());
        CompanyRole role = errors.requiredRole(request.getRole());
        errors.throwIfAny();
        return new RoleChange(request.getCompanyId(), userId, role);
    }

    public Target transfer(TransferOwnershipRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        UUID id = errors.parseUuid("newOwnerUserId", request.getNewOwnerUserId());
        errors.throwIfAny();
        return new Target(request.getCompanyId(), id);
    }

    public PermissionsQuery parsePermissions(CheckPermissionsRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        var permissions = new ArrayList<CompanyPermission>();
        if (request.getPermissionsCount() == 0 || request.getPermissionsCount() > 50) {
            errors.put("permissions", "permissionsBetween(min=1|max=50)");
        } else {
            for (String name : request.getPermissionsList()) {
                try {
                    permissions.add(CompanyPermission.valueOf(name));
                } catch (IllegalArgumentException exception) {
                    errors.put("permissions", "unknownPermission");
                }
            }
        }
        errors.throwIfAny();
        return new PermissionsQuery(request.getCompanyId(), List.copyOf(permissions));
    }

    public MonthRequest close(CloseMonthRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.parseMonth(request.getMonth());
        errors.throwIfAny();
        return new MonthRequest(request.getCompanyId(), month, null);
    }

    public MonthRequest reopen(ReopenMonthRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.parseMonth(request.getMonth());
        String reason = request.getReason().strip();
        if (reason.isEmpty()) {
            errors.put("reason", "required");
        } else if (reason.length() < 5 || reason.length() > 300) {
            errors.put("reason", "charactersBetween(min=5|max=300)");
        } else if (reason.chars().anyMatch(Character::isISOControl)) {
            errors.put("reason", "unsupportedCharacters");
        }
        errors.throwIfAny();
        return new MonthRequest(request.getCompanyId(), month, reason);
    }

    public MonthClosingResponse toResponse(MonthClosing closing) {
        var builder = MonthClosingResponse.newBuilder().setCompanyId(closing.companyId())
            .setLastClosableMonth(closing.lastClosableMonth().toString());
        if (closing.closedThrough() != null) builder.setClosedThrough(closing.closedThrough().toString());
        closing.events().forEach(closingEvent -> {
            var event = MonthClosingEvent.newBuilder().setClosed(closingEvent.closed())
                .setMonth(closingEvent.month().toString())
                .setOccurredAt(toTimestamp(closingEvent.occurredAt()));
            if (closingEvent.reason() != null) event.setReason(closingEvent.reason());
            if (closingEvent.actorName() != null) event.setActorName(closingEvent.actorName());
            builder.addEvents(event);
        });
        return builder.build();
    }

    public FilingRequest parseFiling(GetTaxFilingsRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.parseMonth(request.getMonth());
        errors.throwIfAny();
        return new FilingRequest(request.getCompanyId(), month, null, null);
    }

    public FilingRequest parseFiling(MarkTaxFilingRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.parseMonth(request.getMonth());
        TaxForm form = errors.taxForm(request.getForm());
        LocalDate filedOn = errors.parseDate("filedOn", request.getFiledOn());
        errors.throwIfAny();
        return new FilingRequest(request.getCompanyId(), month, form, filedOn);
    }

    public FilingRequest parseFiling(UndoTaxFilingRequest request) {
        var errors = new Errors();
        errors.companyId(request.getCompanyId());
        YearMonth month = errors.parseMonth(request.getMonth());
        TaxForm form = errors.taxForm(request.getForm());
        errors.throwIfAny();
        return new FilingRequest(request.getCompanyId(), month, form, null);
    }

    public TaxFilingsResponse toResponse(TaxFilings filings) {
        return TaxFilingsResponse.newBuilder().setCompanyId(filings.companyId()).setMonth(filings.month().toString())
            .addAllFilings(filings.filings().stream().map(CompanyManagementGrpcMapper::toEvent).toList())
            .addAllEvents(filings.events().stream().map(CompanyManagementGrpcMapper::toEvent).toList()).build();
    }

    private static TaxFilingEvent toEvent(TaxFilings.Event filingEvent) {
        var event = TaxFilingEvent.newBuilder().setForm(filingEvent.form().code())
            .setFiled(filingEvent.filedOn() != null)
            .setOccurredAt(toTimestamp(filingEvent.occurredAt()));
        if (filingEvent.filedOn() != null) event.setFiledOn(filingEvent.filedOn().toString());
        if (filingEvent.actorName() != null) event.setActorName(filingEvent.actorName());
        return event.build();
    }

    public InvitationQuery invitationQuery(ListInvitationsRequest request, Errors errors) {
        errors.companyId(request.getCompanyId());
        PageQuery page = errors.parsePage(request.getPage(), request.getSize());
        InvitationStatus status = switch (request.getStatus()) {
            case INVITATION_STATUS_UNSPECIFIED -> null;
            case INVITATION_STATUS_PENDING -> InvitationStatus.PENDING;
            case INVITATION_STATUS_ACCEPTED -> InvitationStatus.ACCEPTED;
            case INVITATION_STATUS_EXPIRED -> InvitationStatus.EXPIRED;
            case INVITATION_STATUS_REVOKED -> InvitationStatus.REVOKED;
            case INVITATION_STATUS_DECLINED -> InvitationStatus.DECLINED;
            case UNRECOGNIZED -> { errors.put("status", "invalidValue"); yield null; }
        };
        CompanyRole role = errors.optionalRole(request.getRole());
        InvitationQuery.Sort sort = switch (request.getSort()) {
            case INVITATION_SORT_UNSPECIFIED, INVITATION_SORT_CREATED_AT_DESC -> InvitationQuery.Sort.CREATED_AT_DESC;
            case INVITATION_SORT_CREATED_AT_ASC -> InvitationQuery.Sort.CREATED_AT_ASC;
            case INVITATION_SORT_EXPIRES_AT_ASC -> InvitationQuery.Sort.EXPIRES_AT_ASC;
            case INVITATION_SORT_EXPIRES_AT_DESC -> InvitationQuery.Sort.EXPIRES_AT_DESC;
            case UNRECOGNIZED -> { errors.put("sort", "invalidValue"); yield null; }
        };
        String email = request.getEmail().isBlank() ? null : request.getEmail();
        if (email != null && email.length() > 254) {
            errors.put("email", "tooLong");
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
        PageQuery page = errors.parsePage(request.getPage(), request.getSize());
        MembershipStatus status = switch (request.getStatus()) {
            case MEMBERSHIP_STATUS_UNSPECIFIED -> null;
            case MEMBERSHIP_STATUS_ACTIVE -> MembershipStatus.ACTIVE;
            case MEMBERSHIP_STATUS_SUSPENDED -> MembershipStatus.SUSPENDED;
            case MEMBERSHIP_STATUS_INACTIVE -> MembershipStatus.INACTIVE;
            case UNRECOGNIZED -> { errors.put("status", "invalidValue"); yield null; }
        };
        CompanyRole role = errors.optionalRole(request.getRole());
        if (request.getQuery().strip().length() > MemberQuery.MAX_TEXT_LENGTH) {
            errors.put("q", "maxCharactersExceeded(max=" + MemberQuery.MAX_TEXT_LENGTH + ")");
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
            .setCountry(company.getCountry()).setProvince(company.getProvince()).setMunicipality(company.getMunicipality())
            .setCurrency(company.getCurrency()).setAddress(company.getAddress())
            .setOwnerId(company.getOwnerId()).build();
    }

    public ListMyCompaniesResponse toResponse(List<MyCompanyView> companies) {
        var builder = ListMyCompaniesResponse.newBuilder();
        for (var myCompanyView : companies) {
            builder.addCompanies(MyCompany.newBuilder().setCompanyId(myCompanyView.companyId())
                .setCompanyName(myCompanyView.companyName())
                .setMembershipId(myCompanyView.membershipId().toString()).setRole(toProto(myCompanyView.role()))
                .setMembershipStatus(toProto(myCompanyView.membershipStatus()))
                .setJoinedAt(toTimestamp(myCompanyView.joinedAt()))
                .setCountry(myCompanyView.country()).setLanguage(myCompanyView.language()));
        }
        return builder.build();
    }

    public MembershipResponse toResponse(MembershipView membershipView) {
        return MembershipResponse.newBuilder().setMembershipId(membershipView.membershipId().toString())
            .setCompanyId(membershipView.companyId())
            .setUserId(membershipView.userId().toString()).setRole(toProto(membershipView.role()))
            .setStatus(toProto(membershipView.status()))
            .setJoinedAt(toTimestamp(membershipView.joinedAt())).setUpdatedAt(toTimestamp(membershipView.updatedAt()))
            .build();
    }

    /** Membership plus profile; without a profile (User Service did not respond or the user does not exist) the fields are absent. */
    public MembershipResponse toResponse(MemberView member) {
        MembershipResponse base = toResponse(member.membership());
        MemberProfile profile = member.profile();
        if (profile == null) return base;
        return base.toBuilder().setFirstName(profile.firstName()).setLastName(profile.lastName())
            .setEmail(profile.email()).build();
    }

    public EffectivePermissionsResponse toResponse(EffectivePermissions effectivePermissions) {
        return EffectivePermissionsResponse.newBuilder().setCompanyId(effectivePermissions.companyId())
            .setMembershipId(effectivePermissions.membershipId().toString())
            .setRole(toProto(effectivePermissions.role()))
            .addAllPermissions(effectivePermissions.permissions().stream().map(Enum::name).toList())
            .setReadOnly(effectivePermissions.readOnly())
            .addAllDisabledModules(effectivePermissions.disabledModules().stream().map(Enum::name).toList()).build();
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

    public CompanyInvitationResponse toResponse(InvitationView invitationView) {
        var builder = CompanyInvitationResponse.newBuilder()
            .setId(invitationView.invitationId().toString()).setCompanyId(invitationView.companyId())
            .setEmail(invitationView.email())
            .setRole(toProto(invitationView.role())).setStatus(toProto(invitationView.status()))
            .setInvitedBy(invitationView.invitedBy().toString())
            .setCreatedAt(toTimestamp(invitationView.createdAt())).setExpiresAt(toTimestamp(invitationView.expiresAt()))
            .setUpdatedAt(toTimestamp(invitationView.updatedAt())).setResendCount(invitationView.resendCount())
            .setLastSentAt(toTimestamp(invitationView.lastSentAt()));
        if (invitationView.acceptedAt() != null) builder.setAcceptedAt(toTimestamp(invitationView.acceptedAt()));
        if (invitationView.acceptedBy() != null) builder.setAcceptedBy(invitationView.acceptedBy().toString());
        if (invitationView.revokedAt() != null) builder.setRevokedAt(toTimestamp(invitationView.revokedAt()));
        if (invitationView.revokedBy() != null) builder.setRevokedBy(invitationView.revokedBy().toString());
        if (invitationView.declinedAt() != null) builder.setDeclinedAt(toTimestamp(invitationView.declinedAt()));
        if (invitationView.declinedBy() != null) builder.setDeclinedBy(invitationView.declinedBy().toString());
        return builder.build();
    }

    public DeclineInvitationResponse toResponse(DeclinedInvitation declinedInvitation) {
        return DeclineInvitationResponse.newBuilder().setInvitationId(declinedInvitation.invitationId().toString())
            .setCompanyId(declinedInvitation.companyId()).setInvitationStatus(toProto(declinedInvitation.status()))
            .setDeclinedAt(toTimestamp(declinedInvitation.declinedAt())).build();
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
        for (var myInvitationView : invitations) {
            builder.addInvitations(MyInvitation.newBuilder().setInvitationId(myInvitationView.invitationId().toString())
                .setCompanyId(myInvitationView.companyId()).setCompanyName(myInvitationView.companyName())
                .setRole(toProto(myInvitationView.role()))
                .setCreatedAt(toTimestamp(myInvitationView.createdAt()))
                .setExpiresAt(toTimestamp(myInvitationView.expiresAt())));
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
                put("companyId", "positiveId");
            }
        }

        UUID parseUuid(String field, String value) {
            if (value == null || value.isEmpty()) {
                put(field, "required");
                return null;
            }
            UUID parsed = parseCanonicalUuid(value);
            if (parsed == null) {
                put(field, "invalidUuid");
            }
            return parsed;
        }

        YearMonth parseMonth(String value) {
            if (value.isEmpty()) {
                put("month", "required");
            } else if (!MONTH.matcher(value).matches()) {
                put("month", "invalidMonth");
            } else {
                return YearMonth.parse(value);
            }
            return null;
        }

        TaxForm taxForm(String value) {
            try {
                return TaxForm.ofCode(value);
            } catch (IllegalArgumentException exception) {
                put("form", value.isEmpty() ? "required" : "taxForm");
                return null;
            }
        }

        LocalDate parseDate(String field, String value) {
            if (value.isEmpty()) {
                put(field, "required");
                return null;
            }
            try {
                return LocalDate.parse(value);
            } catch (DateTimeException exception) {
                put(field, "invalidDate");
                return null;
            }
        }

        CompanyRole requiredRole(com.sanigest.contract.company.v1.CompanyRole role) {
            return switch (role) {
                case COMPANY_ROLE_UNSPECIFIED -> { put("role", "required"); yield null; }
                case UNRECOGNIZED -> { put("role", "invalidValue"); yield null; }
                default -> CompanyInvitationGrpcMapper.toDomain(role);
            };
        }

        CompanyRole optionalRole(com.sanigest.contract.company.v1.CompanyRole role) {
            return switch (role) {
                case COMPANY_ROLE_UNSPECIFIED -> null;
                case UNRECOGNIZED -> { put("role", "invalidValue"); yield null; }
                default -> CompanyInvitationGrpcMapper.toDomain(role);
            };
        }

        PageQuery parsePage(int page, int size) {
            if (page < 0 || page > PageQuery.MAX_PAGE) {
                put("page", "between(min=0|max=" + PageQuery.MAX_PAGE + ")");
            }
            if (size < 0 || size > PageQuery.MAX_SIZE) {
                put("size", "between(min=1|max=" + PageQuery.MAX_SIZE + ")");
            }
            return errors.containsKey("page") || errors.containsKey("size") ? null : PageQuery.of(page, size);
        }

        public void throwIfAny() {
            if (!errors.isEmpty()) {
                throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.entrySet().stream()
                    .map(entry -> entry.getKey() + ": " + entry.getValue()).collect(Collectors.joining("; ")));
            }
        }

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
    }
}
