package com.sanigest.company.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.dtos.view.AcceptedCompanyInvitation;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.Instant;
import java.util.Arrays;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Translation of AcceptInvitation. Synthetic tokens: never from real invitations. */
class CompanyInvitationGrpcMapperAcceptTest {

    private static final String TOKEN = "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABC";
    private static final UUID INVITATION = UUID.fromString("7b52d0d8-13dc-40a3-a227-784ce970de01");
    private static final UUID MEMBERSHIP = UUID.fromString("c76aa160-a12f-40ec-a93c-b305fc93dd01");
    private static final UUID USER = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final Instant ACCEPTED_AT = Instant.parse("2026-12-14T16:00:00.123456Z");

    private final CompanyInvitationGrpcMapper mapper = new CompanyInvitationGrpcMapper();

    @Test
    void convertsRequestKeepingTheTokenExactly() {
        var command = mapper.toCommand(request(INVITATION.toString(), TOKEN));

        assertEquals(INVITATION, command.invitationId());
        assertSame(TOKEN, command.token(), "No transformations");
        assertFalse(command.toString().contains(TOKEN), "toString hides the token");
    }

    @Test
    void acceptsUppercaseUuid() {
        assertEquals(INVITATION, mapper.toCommand(request(INVITATION.toString().toUpperCase(), TOKEN)).invitationId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"no-es-uuid", "1-2-3-4-5", "7b52d0d8-13dc-40a3-a227-784ce970de0", " 7b52d0d8-13dc-40a3-a227-784ce970de01",
        "7b52d0d813dc40a3a227784ce970de01"})
    void rejectsInvalidInvitationId(String id) {
        assertInvalid(request(id, TOKEN), "invitationId: invalidUuid");
    }

    @Test
    void rejectsMissingInvitationId() {
        assertInvalid(AcceptInvitationRequest.getDefaultInstance(), "invitationId: required");
    }

    @Test
    void absentTokenIsAllowedButAnEmptyOneIsNot() {
        var withoutToken = AcceptInvitationRequest.newBuilder().setInvitationId(INVITATION.toString()).build();
        assertNull(mapper.toCommand(withoutToken).token());
        assertInvalid(request(INVITATION.toString(), ""), "token: invalidFormat");
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB",     // 42
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABCD",   // 44
        " Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB",    // leading space
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB ",    // trailing space
        "Ab+/0123456789abcdefghijklmnopqrstuvwxyzABC",    // Standard Base64, not URL-safe
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzAB=",    // padding
        "Ab-_0123456789abcdefghijklmnopqrstuvwxyzAñ",     // not ASCII
        "                                           "})
    void rejectsMalformedTokenWithoutEchoingIt(String token) {
        var exception = assertInvalid(request(INVITATION.toString(), token), "token: invalidFormat");
        if (!token.isBlank()) {
            assertFalse(exception.getMessage().contains(token.strip()), "The message does not repeat the value");
        }
    }

    @Test
    void rejectsTooLongTokenWithoutEchoingIt() {
        String token = "A".repeat(10_000);
        var exception = assertInvalid(request(INVITATION.toString(), token), "token: invalidFormat");
        assertTrue(exception.getMessage().length() < 200);
    }

    @Test
    void convertsTheResultWithExplicitEnumsAndExactTimestamp() {
        var response = mapper.toResponse(accepted(CompanyRole.ACCOUNTANT, MembershipStatus.ACTIVE));

        assertEquals(INVITATION.toString(), response.getInvitationId());
        assertEquals(MEMBERSHIP.toString(), response.getMembershipId());
        assertEquals(10L, response.getCompanyId());
        assertEquals(USER.toString(), response.getUserId());
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT, response.getRole());
        assertEquals(com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_ACTIVE, response.getMembershipStatus());
        assertEquals(com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_ACCEPTED, response.getInvitationStatus());
        assertEquals(ACCEPTED_AT.getEpochSecond(), response.getAcceptedAt().getSeconds());
        assertEquals(ACCEPTED_AT.getNano(), response.getAcceptedAt().getNanos());
    }

    @ParameterizedTest
    @CsvSource({
        "ACTIVE,    MEMBERSHIP_STATUS_ACTIVE",
        "SUSPENDED, MEMBERSHIP_STATUS_SUSPENDED",
        "INACTIVE,  MEMBERSHIP_STATUS_INACTIVE",
    })
    void mapsEveryMembershipStatusExplicitly(MembershipStatus domain, com.sanigest.contract.company.v1.MembershipStatus proto) {
        assertEquals(proto, CompanyInvitationGrpcMapper.toProto(domain));
    }

    @Test
    void everyDomainMembershipStatusHasAProtoCounterpart() {
        for (MembershipStatus status : MembershipStatus.values()) {
            var proto = CompanyInvitationGrpcMapper.toProto(status);
            assertNotEquals(com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_UNSPECIFIED, proto);
            assertNotEquals(com.sanigest.contract.company.v1.MembershipStatus.UNRECOGNIZED, proto);
        }
    }

    @ParameterizedTest
    @EnumSource(CompanyRole.class)
    void mapsEveryRoleInTheResult(CompanyRole role) {
        assertEquals(CompanyInvitationGrpcMapper.toProto(role), mapper.toResponse(accepted(role, MembershipStatus.ACTIVE)).getRole());
    }

    @Test
    void protoRoleUnspecifiedOrUnrecognizedHasNoDomainValue() {
        assertThrows(IllegalArgumentException.class,
            () -> CompanyInvitationGrpcMapper.toDomain(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_UNSPECIFIED));
        assertThrows(IllegalArgumentException.class,
            () -> CompanyInvitationGrpcMapper.toDomain(com.sanigest.contract.company.v1.CompanyRole.UNRECOGNIZED));
    }

    @Test
    void responseHasNoSecretFields() {
        var fields = AcceptInvitationRequest.getDescriptor().getFields().stream()
            .map(fieldDescriptor -> fieldDescriptor.getName()).toList();
        assertEquals(java.util.List.of("invitation_id", "token"), fields, "The request only carries id and token");

        var responseFields = com.sanigest.contract.company.v1.AcceptInvitationResponse.getDescriptor().getFields();
        for (var field : responseFields) {
            for (String forbidden : new String[] {"token", "hash", "cipher", "nonce", "aad", "key", "link", "email"}) {
                assertFalse(field.getName().contains(forbidden), field.getName());
            }
        }
        String text = mapper.toResponse(accepted(CompanyRole.VIEWER, MembershipStatus.ACTIVE)).toString().toLowerCase();
        assertTrue(Arrays.stream(new String[] {"token", "hash"}).noneMatch(text::contains), text);
    }

    private static AcceptedCompanyInvitation accepted(CompanyRole role, MembershipStatus status) {
        return new AcceptedCompanyInvitation(INVITATION, MEMBERSHIP, 10L, USER, role, status, InvitationStatus.ACCEPTED,
            ACCEPTED_AT, false);
    }

    private static AcceptInvitationRequest request(String id, String token) {
        return AcceptInvitationRequest.newBuilder().setInvitationId(id).setToken(token).build();
    }

    private ServiceException assertInvalid(AcceptInvitationRequest request, String fragment) {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(request));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().contains(fragment), exception.getMessage());
        return exception;
    }
}
