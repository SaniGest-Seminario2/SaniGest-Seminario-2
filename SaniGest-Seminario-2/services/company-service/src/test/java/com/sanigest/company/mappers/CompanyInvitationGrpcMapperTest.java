package com.sanigest.company.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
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

class CompanyInvitationGrpcMapperTest {

    private static final UUID INVITATION_ID = UUID.fromString("7b52d0d8-13dc-40a3-a227-784ce970de01");
    private static final UUID INVITED_BY = UUID.fromString("e4d929ba-cc79-41ef-88ec-b29998e5889f");

    private final CompanyInvitationGrpcMapper mapper = new CompanyInvitationGrpcMapper();

    @Test
    void convertsRequestIntoCommand() {
        var command = mapper.toCommand(request(10, "accountant@example.com",
            com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT));

        assertEquals(10L, command.companyId());
        assertEquals("accountant@example.com", command.email());
        assertEquals(CompanyRole.ACCOUNTANT, command.role());
    }

    @ParameterizedTest
    @CsvSource({
        "COMPANY_ROLE_OWNER,              OWNER",
        "COMPANY_ROLE_ADMIN,              ADMIN",
        "COMPANY_ROLE_BILLER,             BILLER",
        "COMPANY_ROLE_CASHIER,            CASHIER",
        "COMPANY_ROLE_SELLER,             SELLER",
        "COMPANY_ROLE_PURCHASING_MANAGER, PURCHASING_MANAGER",
        "COMPANY_ROLE_ACCOUNTANT,         ACCOUNTANT",
        "COMPANY_ROLE_VIEWER,             VIEWER",
    })
    void mapsEveryRoleExplicitlyInBothDirections(com.sanigest.contract.company.v1.CompanyRole proto, CompanyRole domain) {
        // OWNER is translated; rejecting it is CompanyInvitationService's responsibility.
        assertEquals(domain, mapper.toCommand(request(1, "a@example.com", proto)).role());
        assertEquals(proto, CompanyInvitationGrpcMapper.toProto(domain));
    }

    @Test
    void everyDomainRoleHasAProtoCounterpart() {
        for (var role : CompanyRole.values()) {
            assertNotEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_UNSPECIFIED,
                CompanyInvitationGrpcMapper.toProto(role));
        }
    }

    @Test
    void rejectsUnspecifiedRole() {
        var error = invalid(CreateInvitationRequest.newBuilder().setCompanyId(1).setEmail("a@example.com").build());
        assertTrue(error.getMessage().contains("role: required"), error.getMessage());
    }

    @Test
    void rejectsUnrecognizedRole() {
        var request = CreateInvitationRequest.newBuilder().setCompanyId(1).setEmail("a@example.com").setRoleValue(99).build();
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.UNRECOGNIZED, request.getRole());

        var error = invalid(request);
        assertTrue(error.getMessage().contains("role: invalidValue"), error.getMessage());
        assertThrows(IllegalArgumentException.class,
            () -> CompanyInvitationGrpcMapper.toDomain(com.sanigest.contract.company.v1.CompanyRole.UNRECOGNIZED));
    }

    @ParameterizedTest
    @ValueSource(longs = {0, -1, Long.MIN_VALUE})
    void rejectsNonPositiveCompanyId(long companyId) {
        var error = invalid(request(companyId, "a@example.com", com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
        assertTrue(error.getMessage().contains("companyId:"), error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "sin-arroba", "a@b", "a@@example.com"})
    void rejectsMissingOrMalformedEmail(String email) {
        var error = invalid(request(1, email, com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
        assertTrue(error.getMessage().contains("email:"), error.getMessage());
    }

    @Test
    void rejectsTooLongEmail() {
        String email = "a".repeat(64) + "@" + "b".repeat(186) + ".com"; // 254 + 1
        assertEquals(255, email.length());
        var error = invalid(request(1, email, com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_VIEWER));
        assertTrue(error.getMessage().contains("email:"), error.getMessage());
    }

    @Test
    void reportsAllProblemsAtOnce() {
        var error = invalid(CreateInvitationRequest.getDefaultInstance());
        assertEquals("companyId: positiveId; email: required; role: required",
            error.getMessage());
    }

    @ParameterizedTest
    @EnumSource(InvitationStatus.class)
    void mapsEveryInvitationStatus(InvitationStatus status) {
        var proto = CompanyInvitationGrpcMapper.toProto(status);
        assertEquals("INVITATION_STATUS_" + status.name(), proto.name());
    }

    @Test
    void convertsResultIntoResponsePreservingIdsAndTimePrecision() {
        Instant createdAt = Instant.parse("2026-12-14T14:00:00.123456789Z");
        Instant expiresAt = Instant.parse("2026-12-16T14:00:00Z");
        var created = new CreatedCompanyInvitation(INVITATION_ID, 10L, "accountant@example.com", CompanyRole.ACCOUNTANT,
            InvitationStatus.PENDING, INVITED_BY, createdAt, expiresAt);

        CompanyInvitationResponse response = mapper.toResponse(created);

        assertEquals(INVITATION_ID.toString(), response.getId());
        assertEquals(10L, response.getCompanyId());
        assertEquals("accountant@example.com", response.getEmail());
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT, response.getRole());
        assertEquals(com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_PENDING, response.getStatus());
        assertEquals(INVITED_BY.toString(), response.getInvitedBy());
        assertEquals(createdAt.getEpochSecond(), response.getCreatedAt().getSeconds());
        assertEquals(123456789, response.getCreatedAt().getNanos());
        assertEquals(createdAt, Instant.ofEpochSecond(response.getCreatedAt().getSeconds(), response.getCreatedAt().getNanos()));
        assertEquals(expiresAt, Instant.ofEpochSecond(response.getExpiresAt().getSeconds(), response.getExpiresAt().getNanos()));
    }

    @Test
    void responseContractHasNoSecretFields() {
        var fields = CompanyInvitationResponse.getDescriptor().getFields().stream()
            .map(fieldDescriptor -> fieldDescriptor.getName().toLowerCase()).toList();
        // 8 original fields + 9 life cycle ones (updated_at, resend_count, last_sent_at, accepted_*, revoked_*,
        // declined_*).
        assertEquals(17, fields.size());
        for (String forbidden : new String[] {"token", "hash", "cipher", "nonce", "aad", "key", "link", "url"}) {
            assertTrue(fields.stream().noneMatch(field -> field.contains(forbidden)), forbidden);
        }
        assertTrue(Arrays.stream(CreateInvitationRequest.getDescriptor().getFields().toArray())
            .map(Object::toString).noneMatch(field -> field.contains("invited_by")),
            "The inviter never comes from the client");
    }

    private ServiceException invalid(CreateInvitationRequest request) {
        var error = assertThrows(ServiceException.class, () -> mapper.toCommand(request));
        assertEquals(ErrorCode.INVALID_ARGUMENT, error.getCode());
        return error;
    }

    private static CreateInvitationRequest request(long companyId, String email,
            com.sanigest.contract.company.v1.CompanyRole role) {
        return CreateInvitationRequest.newBuilder().setCompanyId(companyId).setEmail(email).setRole(role).build();
    }
}
