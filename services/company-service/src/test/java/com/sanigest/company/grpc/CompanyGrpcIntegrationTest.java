package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.company.entity.Company;
import com.sanigest.company.enums.CompanyType;
import com.sanigest.company.enums.EconomicActivity;
import com.sanigest.company.dtos.*;
import com.sanigest.company.service.CompanyService;
import com.sanigest.contract.company.v1.*;
import com.sanigest.security.grpc.GrpcAuthenticationInterceptor;
import com.sanigest.grpc.*;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import jakarta.validation.Validation;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.*;

class CompanyGrpcIntegrationTest {
    @Test
    void authenticatesValidatesAndUsesJwtSubject() throws Exception {
        var decoder = mock(JwtDecoder.class);
        var service = mock(CompanyService.class);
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
        when(company.getTaxId()).thenReturn("123456789");
        when(company.getCompanyType()).thenReturn(CompanyType.PERSONA_JURIDICA);
        when(company.getEconomicActivity()).thenReturn(EconomicActivity.SERVICIOS);
        when(company.getEmail()).thenReturn("test@example.com");
        when(company.getProvince()).thenReturn("Santo Domingo");
        when(company.getMunicipality()).thenReturn("Santo Domingo");
        when(company.getCurrency()).thenReturn("DOP");
        when(company.getAddress()).thenReturn("Street");
        when(company.getOwnerId()).thenReturn("owner-123");
        when(service.create(any(), eq("owner-123"))).thenReturn(company);
        try (var validator = Validation.buildDefaultValidatorFactory();
                var server = new GrpcServer(0, InsecureServerCredentials.create(),
                        ServerInterceptors.intercept(new CompanyGrpcService(service, validator.getValidator()),
                                new GrpcAuthenticationInterceptor(decoder)))) {
            server.start();
            try (var client = new GrpcClient("localhost:" + server.port(), InsecureChannelCredentials.create())) {
                var stub = CompanyServiceGrpc.newBlockingStub(client.channel());
                var request = CreateCompanyRequest.newBuilder().setName("Acme").setLegalName("Acme SRL")
                        .setTaxId("123456789")
                        .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("SERVICIOS").setEmail("test@example.com")
                        .setProvince("Santo Domingo").setMunicipality("Santo Domingo").setCurrency("DOP")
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
                for (var field : new String[] { "name", "taxId", "companyType", "economicActivity", "email", "province",
                        "municipality", "currency" }) {
                    assertTrue(details.contains(field + ": Es obligatorio"), details);
                }
                assertFalse(details.contains("legalName:"));
                assertFalse(details.contains("address:"));
                var severalInvalid = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder()
                                .setCompanyType("INVALIDO").setEconomicActivity("INVALIDO").setName("").build()));
                assertTrue(description(severalInvalid).contains("companyType: valor inv\u00e1lido"));
                assertTrue(description(severalInvalid).contains("economicActivity: valor inv\u00e1lido"));
                assertTrue(description(severalInvalid).contains("name: Es obligatorio"));
                var invalidContact = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder()
                                .setEmail("correo-invalido").setCurrency("ZZZ").build()));
                assertTrue(description(invalidContact).contains("email:"));
                assertTrue(description(invalidContact).contains("currency:"));
                var invalidType = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder().setCompanyType("INVALIDO").build()));
                assertTrue(description(invalidType).contains("companyType: valor inválido"));
                assertTrue(description(invalidType).contains("PERSONA_JURIDICA"));
                var invalidActivity = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder().setEconomicActivity("INVALIDO").build()));
                assertTrue(description(invalidActivity).contains("economicActivity: valor inválido"));
                var missingName = assertThrows(StatusRuntimeException.class,
                        () -> validStub.createCompany(request.toBuilder().setName("").build()));
                assertTrue(description(missingName).contains("name: Es obligatorio"));
                assertEquals("owner-123",
                        validStub.createCompany(request.toBuilder().clearLegalName().clearAddress().build()).getOwnerId());
                var captured = org.mockito.ArgumentCaptor.forClass(CompanyRequest.class);
                verify(service).create(captured.capture(), eq("owner-123"));
                assertEquals("Acme", captured.getValue().legalName());
                assertEquals("", captured.getValue().address());
            }
        }
    }

    private static String description(StatusRuntimeException e) {
        var description = e.getStatus().getDescription();
        assertNotNull(description);
        return description;
    }
}
