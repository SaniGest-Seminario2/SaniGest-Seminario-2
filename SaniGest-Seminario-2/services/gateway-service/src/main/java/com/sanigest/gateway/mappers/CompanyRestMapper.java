package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.DeclineInvitationResponse;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CompanyRole;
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
import com.sanigest.gateway.dtos.CompanyBody;
import com.sanigest.gateway.dtos.DeclinedInvitationBody;
import com.sanigest.gateway.dtos.EffectivePermissionsBody;
import com.sanigest.gateway.dtos.InvitationDetailBody;
import com.sanigest.gateway.dtos.MembershipBody;
import com.sanigest.gateway.dtos.MyCompanyBody;
import com.sanigest.gateway.dtos.MyInvitationBody;
import com.sanigest.gateway.dtos.OwnershipTransferBody;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.PermissionCheckBody;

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

    public static CompanyBody company(CompanyResponse c) {
        return new CompanyBody(c.getId(), c.getName(), c.getLegalName(), c.getTaxId(), c.getCompanyType(),
            c.getEconomicActivity(), c.getEmail(), c.getCountry(), c.getProvince(), c.getMunicipality(), c.getCurrency(), c.getAddress(),
            c.getOwnerId());
    }

    public static List<MyCompanyBody> myCompanies(ListMyCompaniesResponse response) {
        return response.getCompaniesList().stream()
            .map(c -> new MyCompanyBody(c.getCompanyId(), c.getCompanyName(), c.getMembershipId(), role(c.getRole()),
                membershipStatus(c.getMembershipStatus()), instant(c.hasJoinedAt(), c.getJoinedAt()), c.getLanguage(), c.getCountry()))
            .toList();
    }

    public static MembershipBody membership(MembershipResponse m) {
        return new MembershipBody(m.getMembershipId(), m.getCompanyId(), m.getUserId(), role(m.getRole()),
            membershipStatus(m.getStatus()), instant(m.hasJoinedAt(), m.getJoinedAt()),
            instant(m.hasUpdatedAt(), m.getUpdatedAt()), m.hasFirstName() ? m.getFirstName() : null,
            m.hasLastName() ? m.getLastName() : null, m.hasEmail() ? m.getEmail() : null);
    }

    public static EffectivePermissionsBody permissions(EffectivePermissionsResponse p) {
        return new EffectivePermissionsBody(p.getCompanyId(), p.getMembershipId(), role(p.getRole()),
            List.copyOf(p.getPermissionsList()), p.getReadOnly());
    }

    public static PermissionCheckBody permissionCheck(CheckPermissionsResponse r) {
        var decisions = new LinkedHashMap<String, Boolean>();
        r.getDecisionsList().forEach(d -> decisions.put(d.getPermission(), d.getAllowed()));
        String role = r.getRole() == CompanyRole.COMPANY_ROLE_UNSPECIFIED ? null : role(r.getRole());
        return new PermissionCheckBody(r.getAllowed(), role, decisions);
    }

    public static InvitationDetailBody invitation(CompanyInvitationResponse i) {
        return new InvitationDetailBody(i.getId(), i.getCompanyId(), i.getEmail(), role(i.getRole()),
            invitationStatus(i.getStatus()), i.getInvitedBy(), instant(i.hasCreatedAt(), i.getCreatedAt()),
            instant(i.hasExpiresAt(), i.getExpiresAt()), instant(i.hasUpdatedAt(), i.getUpdatedAt()), i.getResendCount(),
            instant(i.hasLastSentAt(), i.getLastSentAt()), instant(i.hasAcceptedAt(), i.getAcceptedAt()),
            blankToNull(i.getAcceptedBy()), instant(i.hasRevokedAt(), i.getRevokedAt()), blankToNull(i.getRevokedBy()),
            instant(i.hasDeclinedAt(), i.getDeclinedAt()), blankToNull(i.getDeclinedBy()));
    }

    public static DeclinedInvitationBody declined(DeclineInvitationResponse r) {
        return new DeclinedInvitationBody(r.getInvitationId(), r.getCompanyId(), invitationStatus(r.getInvitationStatus()),
            instant(r.hasDeclinedAt(), r.getDeclinedAt()));
    }

    public static PageBody<InvitationDetailBody> invitations(ListInvitationsResponse r) {
        return page(r.getInvitationsList().stream().map(CompanyRestMapper::invitation).toList(), r.getPage());
    }

    public static List<MyInvitationBody> myInvitations(ListMyInvitationsResponse r) {
        return r.getInvitationsList().stream()
            .map(i -> new MyInvitationBody(i.getInvitationId(), i.getCompanyId(), i.getCompanyName(), role(i.getRole()),
                instant(i.hasCreatedAt(), i.getCreatedAt()), instant(i.hasExpiresAt(), i.getExpiresAt())))
            .toList();
    }

    public static PageBody<MembershipBody> members(ListMembersResponse r) {
        return page(r.getMembersList().stream().map(CompanyRestMapper::membership).toList(), r.getPage());
    }

    public static OwnershipTransferBody transfer(TransferOwnershipResponse r) {
        return new OwnershipTransferBody(r.getCompanyId(), membership(r.getPreviousOwner()), membership(r.getNewOwner()));
    }

    // --- Enums ------------------------------------------------------------------------------------------------------

    public static String role(CompanyRole role) {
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
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String domainName(String name, String prefix, boolean unspecified) {
        if (unspecified || !name.startsWith(prefix)) {
            throw unexpected();
        }
        return name.substring(prefix.length());
    }

    // --- Utilities -------------------------------------------------------------------------------------------------

    private static <T> PageBody<T> page(List<T> items, PageInfo page) {
        return new PageBody<>(items, page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static Instant instant(boolean present, Timestamp timestamp) {
        return present ? Instant.ofEpochSecond(timestamp.getSeconds(), timestamp.getNanos()) : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static StatusRuntimeException unexpected() {
        return Status.INTERNAL.withDescription("Unrecognized response from Company Service").asRuntimeException();
    }
}
