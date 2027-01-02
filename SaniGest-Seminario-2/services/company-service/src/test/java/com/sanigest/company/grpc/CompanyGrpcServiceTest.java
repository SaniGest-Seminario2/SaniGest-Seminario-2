package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.service.CompanyService;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.security.grpc.GrpcSecurityContext;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import jakarta.validation.Validation;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.security.oauth2.jwt.Jwt;

/** CreateCompany errors: codes preserved and no persistence if the identity fails. */
class CompanyGrpcServiceTest {

    private final CompanyService service = mock(CompanyService.class);
    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);

    @ParameterizedTest
    @CsvSource({
        "UNAUTHENTICATED,   UNAUTHENTICATED,   Authentication required",
        "NOT_FOUND,         NOT_FOUND,         User not found",
        "PERMISSION_DENIED, PERMISSION_DENIED, The email address is not verified",
        "PERMISSION_DENIED, PERMISSION_DENIED, The account is not active",
        "UNAVAILABLE,       UNAVAILABLE,       The users service is not available",
        "DEADLINE_EXCEEDED, DEADLINE_EXCEEDED, The users service did not answer in time",
    })
    void preservesIdentityErrorsAndDoesNotPersist(ErrorCode code, Status.Code expected, String message) {
        when(resolver.resolve()).thenThrow(new ServiceException(code, message));

        var error = call(validRequest());

        assertEquals(expected, error.getStatus().getCode());
        assertEquals(message, error.getStatus().getDescription());
        verifyNoInteractions(service);
    }

    @Test
    void taxIdIsCheckedAgainstTheCompanyType() {
        var wrongDigit = call(validRequest().toBuilder().setTaxId("401007552").build());
        assertEquals("taxId: invalidRnc", wrongDigit.getStatus().getDescription());

        var cedula = call(validRequest().toBuilder().setTaxId("00113918205").build());
        assertEquals("taxId: invalidRnc", cedula.getStatus().getDescription());
        verifyNoInteractions(resolver, service);
    }

    @Test
    void invalidDataIsRejectedBeforeResolvingIdentity() {
        var error = call(validRequest().toBuilder().setTaxId("abc").build());

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        verifyNoInteractions(resolver, service);
    }

    @Test
    void unknownModulesAreRejected() {
        var error = call(validRequest().toBuilder().putModules("POS", true).putModules("CASINO", true).build());

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        assertTrue(error.getStatus().getDescription().startsWith("module: invalidValueList("), error.getStatus().getDescription());
        verifyNoInteractions(resolver, service);
    }

    @Test
    void unexpectedPersistenceErrorsAreInternalWithoutDetails() {
        when(resolver.resolve()).thenReturn(new com.sanigest.company.dtos.integration.CurrentUserIdentity(
            java.util.UUID.randomUUID(), "carlos@example.com", true));
        when(service.create(any(), any())).thenThrow(new IllegalStateException(
            "ERROR: insert into company_memberships violates constraint uk_company_memberships_company_user"));

        var error = call(validRequest());

        assertEquals(Status.Code.INTERNAL, error.getStatus().getCode());
        assertFalse(error.getStatus().getDescription().contains("company_memberships"));
    }

    @Test
    void aSaniGestAccountCannotRegisterCompanies() {
        var error = call(validRequest(), "USER", "PLATFORM_ADMIN");

        assertEquals(Status.Code.PERMISSION_DENIED, error.getStatus().getCode());
        verifyNoInteractions(resolver, service);
    }

    private StatusRuntimeException call(CreateCompanyRequest request) {
        return call(request, "USER");
    }

    private StatusRuntimeException call(CreateCompanyRequest request, String... roles) {
        var error = new AtomicReference<Throwable>();
        var jwt = Jwt.withTokenValue("t").header("alg", "RS256").subject("s")
            .claim("realm_access", Map.of("roles", List.of(roles))).build();
        try (var factory = Validation.buildDefaultValidatorFactory();
                var security = mockStatic(GrpcSecurityContext.class)) {
            security.when(GrpcSecurityContext::getJwt).thenReturn(jwt);
            new CompanyGrpcService(service, factory.getValidator(), resolver,
                mock(com.sanigest.company.utils.facade.CompanyInvitationFacade.class), new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper())
                .createCompany(request,
                new StreamObserver<>() {
                    @Override public void onNext(CompanyResponse value) { fail("No response was expected"); }
                    @Override public void onError(Throwable throwable) { error.set(throwable); }
                    @Override public void onCompleted() { }
                });
        }
        return assertInstanceOf(StatusRuntimeException.class, error.get());
    }

    static CreateCompanyRequest validRequest() {
        return CreateCompanyRequest.newBuilder().setName("Acme").setLegalName("Acme SRL").setTaxId("401007551")
            .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("SERVICIOS").setEmail("test@example.com")
            .setCountry("DO").setProvince("Santo Domingo").setMunicipality("Santo Domingo").setCurrency("DOP")
            .setAddress("Street").build();
    }
}
