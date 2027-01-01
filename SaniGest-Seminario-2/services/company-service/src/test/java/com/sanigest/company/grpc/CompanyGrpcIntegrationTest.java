package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.command.CreateCompanyCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.entity.Company;
import com.sanigest.company.enums.category.EconomicActivity;
import com.sanigest.company.enums.type.CompanyType;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.service.CompanyService;
import com.sanigest.contract.company.v1.*;
import com.sanigest.grpc.*;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import jakarta.validation.Validation;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.*;

class CompanyGrpcIntegrationTest {
    private static final UUID INTERNAL_ID = UUID.fromString("550e8400-e29b-41d4-a716-446655440000");

    @Test
    void authenticatesValidatesAndUsesInternalUserId() throws Exception {
        var decoder = mock(JwtDecoder.class);
        var service = mock(CompanyService.class);
        var resolver = mock(CurrentUserResolver.class);
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(INTERNAL_ID, "test@example.com", true));
        var jwt = Jwt.withTokenValue("valid")
                .header("alg", "none")
                .issuer("http://localhost:8080/realms/sanigest")
                .subject("owner-123")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .build();
        when(decoder.decode("valid")).thenReturn(jwt);
        when(decoder.decode("invalid")).thenThrow(new BadJwtException("invalid"));
        var company = mock(Company.class);
        when(company.getId()).thenReturn(1L);
        when(company.getName()).thenReturn("Acme");
        when(company.getLegalName()).thenReturn("Acme SRL");
        when(company.getTaxId()).thenReturn("401007551");
        when(company.getCompanyType()).thenReturn(CompanyType.PERSONA_JURIDICA);
        when(company.getEconomicActivity()).thenReturn(EconomicActivity.SERVICIOS);
        when(company.getEmail()).thenReturn("test@example.com");
        when(company.getCountry()).thenReturn("DO");
        when(company.getProvince()).thenReturn("Santo Domingo");
        when(company.getMunicipality()).thenReturn("Santo Domingo");
        when(company.getCurrency()).thenReturn("DOP");
        when(company.getAddress()).thenReturn("Street");
        when(company.getOwnerId()).thenReturn(INTERNAL_ID.toString());
        when(service.create(any(), eq(INTERNAL_ID))).thenReturn(company);
        try (var validator = Validation.buildDefaultValidatorFactory();
                var server = new GrpcServer(0, InsecureServerCredentials.create(),
                        ServerInterceptors.intercept(new CompanyGrpcService(service, validator.getValidator(), resolver,
                                mock(com.sanigest.company.utils.facade.CompanyInvitationFacade.class), new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper()),
                                new GrpcAuthenticationInterceptor(decoder)))) {
            server.start();
            try (var client = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
                var stub = CompanyServiceGrpc.newBlockingStub(client.channel());
                var request = CreateCompanyRequest.newBuilder().setName("Acme").setLegalName("Acme SRL")
                        .setTaxId("401007551")
                        .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("SERVICIOS").setEmail("test@example.com")
                        .setCountry("DO").setProvince("Santo Domingo").setMunicipality("Santo Domingo").setCurrency("DOP")
                        .setAddress("Street").build();
                assertEquals(Status.Code.UNAUTHENTICATED,
                        assertThrows(StatusRuntimeException.class, () -> stub.createCompany(request)).getStatus()
                                .getCode());
                var metadata = new Metadata();
                metadata.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer invalid");
                var invalidStub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(metadata));
                assertEquals(Status.Code.UNAUTHENTICATED,
                        assertThrows(StatusRuntimeException.class, () -> invalidStub.createCompany(request)).getStatus()
                                .getCode());
                var validMetadata = new Metadata();
                validMetadata.put(Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER), "Bearer valid");
                var validStub = stub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(validMetadata));
                assertEquals(Status.Code.INVALID_ARGUMENT,
                        assertThrows(StatusRuntimeException.class,
                                () -> validStub.createCompany(request.toBuilder().setTaxId("bad").build())).getStatus()
                                .getCode());
                var empty = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(CreateCompanyRequest.getDefaultInstance()));
                var details = description(empty);
                for (var field : new String[] { "name", "taxId", "companyType", "economicActivity", "email", "country",
                        "province", "municipality", "currency" }) {
                    assertTrue(details.contains(field + ": required"), details);
                }
                assertFalse(details.contains("legalName:"));
                assertFalse(details.contains("address:"));
                var severalInvalid = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder()
                                .setCompanyType("INVALIDO").setEconomicActivity("INVALIDO").setName("").build()));
                assertTrue(description(severalInvalid).contains("companyType: invalidValue"));
                assertTrue(description(severalInvalid).contains("economicActivity: invalidValue"));
                assertTrue(description(severalInvalid).contains("name: required"));
                var invalidContact = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder()
                                .setEmail("correo-invalido").setCurrency("ZZZ").build()));
                assertTrue(description(invalidContact).contains("email:"));
                assertTrue(description(invalidContact).contains("currency:"));
                // No other country can open a company yet, whatever its form.
                for (var country : new String[] { "US", "do", "República Dominicana" }) {
                    var unavailable = assertThrows(StatusRuntimeException.class,
                            () -> validStub.createCompany(request.toBuilder().setCountry(country).build()));
                    assertTrue(description(unavailable).contains("country: countryNotAvailable"), country);
                }
                var invalidType = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder().setCompanyType("INVALIDO").build()));
                assertTrue(description(invalidType).contains("companyType: invalidValue"));
                assertTrue(description(invalidType).contains("PERSONA_JURIDICA"));
                var invalidActivity = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder().setEconomicActivity("INVALIDO").build()));
                assertTrue(description(invalidActivity).contains("economicActivity: invalidValue"));
                var missingName = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder().setName("").build()));
                assertTrue(description(missingName).contains("name: required"));
                var created = validStub.createCompany(request.toBuilder().clearLegalName().clearAddress().build());
                assertEquals(INTERNAL_ID.toString(), created.getOwnerId());
                assertNotEquals("owner-123", created.getOwnerId(), "It must not use the Keycloak subject");
                var captured = org.mockito.ArgumentCaptor.forClass(CreateCompanyCommand.class);
                verify(service).create(captured.capture(), eq(INTERNAL_ID));
                // Invalid requests are rejected before querying User Service.
                verify(resolver, times(1)).resolve();
                assertEquals("Acme", captured.getValue().legalName());
                assertEquals("", captured.getValue().address());
            }
        }
    }

    private static String description(StatusRuntimeException exception) {
        var description = exception.getStatus().getDescription();
        assertNotNull(description);
        return description;
    }
}
