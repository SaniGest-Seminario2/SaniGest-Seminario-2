package com.sanigest.gateway.mappers.company;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyRole;
import com.sanigest.contract.company.v1.DeclineInvitationResponse;
import com.sanigest.contract.company.v1.EffectivePermissionsResponse;
import com.sanigest.contract.company.v1.InvitationStatus;
import com.sanigest.contract.company.v1.ListInvitationsResponse;
import com.sanigest.contract.company.v1.ListMembersResponse;
import com.sanigest.contract.company.v1.ListMyCompaniesResponse;
import com.sanigest.contract.company.v1.ListMyInvitationsResponse;
import com.sanigest.contract.company.v1.MembershipResponse;
import com.sanigest.contract.company.v1.MembershipStatus;
import com.sanigest.contract.company.v1.PageInfo;
import com.sanigest.contract.company.v1.TransferOwnershipResponse;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.company.CompanyBody;
import com.sanigest.gateway.dtos.company.EffectivePermissionsBody;
import com.sanigest.gateway.dtos.company.MembershipBody;
import com.sanigest.gateway.dtos.company.MyCompanyBody;
import com.sanigest.gateway.dtos.company.OwnershipTransferBody;
import com.sanigest.gateway.dtos.company.PermissionCheckBody;
import com.sanigest.gateway.dtos.invitation.DeclinedInvitationBody;
import com.sanigest.gateway.dtos.invitation.InvitationDetailBody;
import com.sanigest.gateway.dtos.invitation.MyInvitationBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;

/**
 * Conversion between Company Service's gRPC contract and the Gateway's JSON. Enums are exposed by their domain name
 * ({@code CASHIER}, {@code PENDING}). An unknown value in a response means misaligned contracts and is translated to
 * INTERNAL (masked for the client), never to a made-up value.
 */
public final class CompanyRestMapper {

    /** Those {@link #parseRole} accepts, for the validation messages. */
    public static final String ROLES = "OWNER, ADMIN, BILLER, CASHIER, SELLER, PURCHASING_MANAGER, ACCOUNTANT, VIEWER";
    private static final String ROLE_PREFIX = "COMPANY_ROLE_";
    private static final String INVITATION_STATUS_PREFIX = "INVITATION_STATUS_";
    private static final String MEMBERSHIP_STATUS_PREFIX = "MEMBERSHIP_STATUS_";

    private CompanyRestMapper() {}

    // --- Responses -------------------------------------------------------------------------------------------------

    public static CompanyBody toCompany(CompanyResponse response) {
        return new CompanyBody(response.getId(), response.getName(), response.getLegalName(), response.getTaxId(),
            response.getCompanyType(),
            response.getEconomicActivity(), response.getEmail(), response.getCountry(), response.getProvince(),
            response.getMunicipality(), response.getCurrency(), response.getAddress(),
            response.getOwnerId());
    }

    public static List<MyCompanyBody> myCompanies(ListMyCompaniesResponse response) {
        return response.getCompaniesList().stream()
            .map(myCompany -> new MyCompanyBody(myCompany.getCompanyId(), myCompany.getCompanyName(),
                myCompany.getMembershipId(), toRole(myCompany.getRole()),
                membershipStatus(myCompany.getMembershipStatus()),
                toInstant(myCompany.hasJoinedAt(), myCompany.getJoinedAt()), myCompany.getLanguage(),
                myCompany.getCountry()))
            .toList();
    }

    public static MembershipBody toMembership(MembershipResponse response) {
        return new MembershipBody(response.getMembershipId(), response.getCompanyId(), response.getUserId(),
            toRole(response.getRole()),
            membershipStatus(response.getStatus()), toInstant(response.hasJoinedAt(), response.getJoinedAt()),
            toInstant(response.hasUpdatedAt(), response.getUpdatedAt()),
            response.hasFirstName() ? response.getFirstName() : null,
            response.hasLastName() ? response.getLastName() : null, response.hasEmail() ? response.getEmail() : null);
    }

    public static EffectivePermissionsBody toPermissions(EffectivePermissionsResponse response) {
        return new EffectivePermissionsBody(response.getCompanyId(), response.getMembershipId(),
            toRole(response.getRole()),
            List.copyOf(response.getPermissionsList()), response.getReadOnly(),
            List.copyOf(response.getDisabledModulesList()));
    }

    public static PermissionCheckBody permissionCheck(CheckPermissionsResponse response) {
        var decisions = new LinkedHashMap<String, Boolean>();
        response.getDecisionsList().forEach(permissionDecision -> decisions.put(permissionDecision.getPermission(),
            permissionDecision.getAllowed()));
        String role = response.getRole() == CompanyRole.COMPANY_ROLE_UNSPECIFIED ? null : toRole(response.getRole());
        return new PermissionCheckBody(response.getAllowed(), role, decisions);
    }

    public static InvitationDetailBody toInvitation(CompanyInvitationResponse response) {
        return new InvitationDetailBody(response.getId(), response.getCompanyId(), response.getEmail(),
            toRole(response.getRole()),
            invitationStatus(response.getStatus()), response.getInvitedBy(),
            toInstant(response.hasCreatedAt(), response.getCreatedAt()),
            toInstant(response.hasExpiresAt(), response.getExpiresAt()),
            toInstant(response.hasUpdatedAt(), response.getUpdatedAt()), response.getResendCount(),
            toInstant(response.hasLastSentAt(), response.getLastSentAt()),
            toInstant(response.hasAcceptedAt(), response.getAcceptedAt()),
            blankToNull(response.getAcceptedBy()), toInstant(response.hasRevokedAt(), response.getRevokedAt()),
            blankToNull(response.getRevokedBy()),
            toInstant(response.hasDeclinedAt(), response.getDeclinedAt()), blankToNull(response.getDeclinedBy()));
    }

    public static DeclinedInvitationBody toDeclined(DeclineInvitationResponse response) {
        return new DeclinedInvitationBody(response.getInvitationId(), response.getCompanyId(),
            invitationStatus(response.getInvitationStatus()),
            toInstant(response.hasDeclinedAt(), response.getDeclinedAt()));
    }

    public static PageBody<InvitationDetailBody> toInvitations(ListInvitationsResponse response) {
        return toPage(response.getInvitationsList().stream().map(CompanyRestMapper::toInvitation).toList(),
            response.getPage());
    }

    public static List<MyInvitationBody> myInvitations(ListMyInvitationsResponse response) {
        return response.getInvitationsList().stream()
            .map(myInvitation -> new MyInvitationBody(myInvitation.getInvitationId(), myInvitation.getCompanyId(),
                myInvitation.getCompanyName(), toRole(myInvitation.getRole()),
                toInstant(myInvitation.hasCreatedAt(), myInvitation.getCreatedAt()),
                toInstant(myInvitation.hasExpiresAt(), myInvitation.getExpiresAt())))
            .toList();
    }

    public static PageBody<MembershipBody> toMembers(ListMembersResponse response) {
        return toPage(response.getMembersList().stream().map(CompanyRestMapper::toMembership).toList(),
            response.getPage());
    }

    public static OwnershipTransferBody transfer(TransferOwnershipResponse response) {
        return new OwnershipTransferBody(response.getCompanyId(), toMembership(response.getPreviousOwner()),
            toMembership(response.getNewOwner()));
    }

    // --- Enums ------------------------------------------------------------------------------------------------------

    public static String toRole(CompanyRole role) {
        return domainName(role.name(), ROLE_PREFIX, role == CompanyRole.COMPANY_ROLE_UNSPECIFIED);
    }

    public static String invitationStatus(InvitationStatus status) {
        return domainName(status.name(), INVITATION_STATUS_PREFIX, status == InvitationStatus.INVITATION_STATUS_UNSPECIFIED);
    }

    public static String membershipStatus(MembershipStatus status) {
        return domainName(status.name(), MEMBERSHIP_STATUS_PREFIX, status == MembershipStatus.MEMBERSHIP_STATUS_UNSPECIFIED);
    }

    /** Domain name → contract enum, or {@code null} if it does not correspond to any specific value. */
    public static CompanyRole parseRole(String value) {
        return parse(value, ROLE_PREFIX, CompanyRole.class, CompanyRole.COMPANY_ROLE_UNSPECIFIED);
    }

    public static InvitationStatus parseInvitationStatus(String value) {
        return parse(value, INVITATION_STATUS_PREFIX, InvitationStatus.class, InvitationStatus.INVITATION_STATUS_UNSPECIFIED);
    }

    public static MembershipStatus parseMembershipStatus(String value) {
        return parse(value, MEMBERSHIP_STATUS_PREFIX, MembershipStatus.class, MembershipStatus.MEMBERSHIP_STATUS_UNSPECIFIED);
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String domainName(String name, String prefix, boolean unspecified) {
        if (unspecified || !name.startsWith(prefix)) {
            throw unexpectedResponse();
        }
        return name.substring(prefix.length());
    }

    // --- Utilities -------------------------------------------------------------------------------------------------

    private static <T> PageBody<T> toPage(List<T> items, PageInfo page) {
        return new PageBody<>(items, page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static Instant toInstant(boolean present, Timestamp timestamp) {
        return present ? Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos()) : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static StatusRuntimeException unexpectedResponse() {
        return Status.INTERNAL.withDescription("Unrecognized response from Company Service").asRuntimeException();
    }
}
