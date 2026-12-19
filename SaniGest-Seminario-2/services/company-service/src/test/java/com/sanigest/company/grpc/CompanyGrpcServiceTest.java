package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.company.service.CompanyService;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.contract.company.v1.CompanyResponse;
import com.sanigest.contract.company.v1.CreateCompanyRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import jakarta.validation.Validation;

import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;

/** Errores de CreateCompany: códigos preservados y ninguna persistencia si falla la identidad. */
class CompanyGrpcServiceTest {

    private final CompanyService service = mock(CompanyService.class);
    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);

    @ParameterizedTest
    @CsvSource({
        "UNAUTHENTICATED,   UNAUTHENTICATED,   Se requiere autenticación",
        "NOT_FOUND,         NOT_FOUND,         Usuario no encontrado",
        "PERMISSION_DENIED, PERMISSION_DENIED, Debe verificar su correo electrónico",
        "PERMISSION_DENIED, PERMISSION_DENIED, La cuenta no se encuentra activa",
        "UNAVAILABLE,       UNAVAILABLE,       El servicio de usuarios no está disponible",
        "DEADLINE_EXCEEDED, DEADLINE_EXCEEDED, El servicio de usuarios no respondió a tiempo",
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
        assertEquals("taxId: Debe ser un RNC válido (9 dígitos)", wrongDigit.getStatus().getDescription());

        var cedula = call(validRequest().toBuilder().setTaxId("00113918205").build());
        assertEquals("taxId: Debe ser un RNC válido (9 dígitos)", cedula.getStatus().getDescription());
        verifyNoInteractions(resolver, service);
    }

    @Test
    void invalidDataIsRejectedBeforeResolvingIdentity() {
        var error = call(validRequest().toBuilder().setTaxId("abc").build());

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        verifyNoInteractions(resolver, service);
    }

    @Test
    void unexpectedPersistenceErrorsAreInternalWithoutDetails() {
        when(resolver.resolve()).thenReturn(new com.sanigest.company.dtos.CurrentUserIdentity(
            java.util.UUID.randomUUID(), "carlos@example.com", true));
        when(service.create(any(), any())).thenThrow(new IllegalStateException(
            "ERROR: insert into company_memberships violates constraint uk_company_memberships_company_user"));

        var error = call(validRequest());

        assertEquals(Status.Code.INTERNAL, error.getStatus().getCode());
        assertFalse(error.getStatus().getDescription().contains("company_memberships"));
    }

    private StatusRuntimeException call(CreateCompanyRequest request) {
        var error = new AtomicReference<Throwable>();
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            new CompanyGrpcService(service, factory.getValidator(), resolver,
                mock(com.sanigest.company.service.CompanyInvitationFacade.class), new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.service.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper())
                .createCompany(request,
                new StreamObserver<>() {
                    @Override public void onNext(CompanyResponse value) { fail("No se esperaba respuesta"); }
                    @Override public void onError(Throwable t) { error.set(t); }
                    @Override public void onCompleted() { }
                });
        }
        return assertInstanceOf(StatusRuntimeException.class, error.get());
    }

    static CreateCompanyRequest validRequest() {
        return CreateCompanyRequest.newBuilder().setName("Acme").setLegalName("Acme SRL").setTaxId("401007551")
            .setCompanyType("PERSONA_JURIDICA").setEconomicActivity("SERVICIOS").setEmail("test@example.com")
            .setProvince("Santo Domingo").setMunicipality("Santo Domingo").setCurrency("DOP")
            .setAddress("Street").build();
    }
}
