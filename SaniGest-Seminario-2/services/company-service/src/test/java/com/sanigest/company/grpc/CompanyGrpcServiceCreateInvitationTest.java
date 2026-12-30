package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.company.dtos.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.CreatedCompanyInvitation;
import com.sanigest.company.enums.CompanyRole;
import com.sanigest.company.enums.InvitationStatus;
import com.sanigest.company.service.CompanyInvitationFacade;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.dtos.CurrentUserIdentity;
import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.contract.company.v1.CompanyInvitationResponse;
import com.sanigest.contract.company.v1.CreateInvitationRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;

import jakarta.validation.Validation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;

/**
 * CreateInvitation in the gRPC layer: it delegates to the existing facade (identity outside the
 * transaction) and to CompanyInvitationService (business rules, simulated here). It checks translation,
 * codes and termination.
 */
class CompanyGrpcServiceCreateInvitationTest {

    private static final UUID ACTOR = UUID.fromString("e4d929ba-cc79-41ef-88ec-b29998e5889f");
    private static final UUID INVITATION = UUID.fromString("7b52d0d8-13dc-40a3-a227-784ce970de01");
    private static final Instant CREATED = Instant.parse("2026-12-14T14:00:00Z");
    private static final Instant EXPIRES = Instant.parse("2026-12-16T14:00:00Z");

    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);
    private final CompanyInvitationService invitationService = mock(CompanyInvitationService.class);
    private final CompanyService companyService = mock(CompanyService.class);
    private final CompanyGrpcService grpc;

    CompanyGrpcServiceCreateInvitationTest() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            grpc = new CompanyGrpcService(companyService, factory.getValidator(), resolver,
                new CompanyInvitationFacade(resolver, invitationService,
                    mock(com.sanigest.company.service.AcceptInvitationService.class),
                    new com.sanigest.company.metrics.InvitationAcceptanceMetrics(new io.micrometer.core.instrument.simple.SimpleMeterRegistry())), new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.service.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper());
        }
    }

    @Test
    void createsInvitationWithTheResolvedInternalUserAndMapsTheResponse() {
        var identity = new CurrentUserIdentity(ACTOR, "owner@example.com", true);
        when(resolver.resolve()).thenReturn(identity);
        when(invitationService.createInvitation(any(), eq(identity))).thenReturn(created());

        var observer = call(validRequest());

        assertEquals(List.of("next", "completed"), observer.events);
        var response = observer.value;
        assertEquals(INVITATION.toString(), response.getId());
        assertEquals(10L, response.getCompanyId());
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT, response.getRole());
        assertEquals(com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_PENDING, response.getStatus());
        assertEquals(ACTOR.toString(), response.getInvitedBy(), "Internal UUID from User Service, not the Keycloak sub");
        assertEquals(CREATED.getEpochSecond(), response.getCreatedAt().getSeconds());
        assertEquals(EXPIRES.getEpochSecond(), response.getExpiresAt().getSeconds());

        var command = ArgumentCaptor.forClass(CreateCompanyInvitationCommand.class);
        verify(resolver).resolve();
        verify(invitationService).createInvitation(command.capture(), eq(identity));
        assertEquals(new CreateCompanyInvitationCommand(10L, "accountant@example.com", CompanyRole.ACCOUNTANT), command.getValue());
        verifyNoInteractions(companyService);
    }

    @Test
    void responseNeverCarriesSecrets() {
        var identity = new CurrentUserIdentity(ACTOR, "owner@example.com", true);
        when(resolver.resolve()).thenReturn(identity);
        when(invitationService.createInvitation(any(), any())).thenReturn(created());

        String text = call(validRequest()).value.toString().toLowerCase();

        for (String forbidden : new String[] {"token", "hash", "cipher", "nonce", "key"}) {
            assertFalse(text.contains(forbidden), forbidden);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "UNAUTHENTICATED,   UNAUTHENTICATED,   Se requiere autenticación",
        "PERMISSION_DENIED, PERMISSION_DENIED, La cuenta no se encuentra activa",
        "PERMISSION_DENIED, PERMISSION_DENIED, Debes verificar tu correo electrónico",
        "NOT_FOUND,         NOT_FOUND,         Perfil de usuario no encontrado",
        "UNAVAILABLE,       UNAVAILABLE,       El servicio de usuarios no está disponible",
        "DEADLINE_EXCEEDED, DEADLINE_EXCEEDED, El servicio de usuarios no respondió a tiempo",
    })
    void identityErrorsArePreservedAndNothingIsPersisted(ErrorCode code, Status.Code expected, String message) {
        when(resolver.resolve()).thenThrow(new ServiceException(code, message));

        var error = call(validRequest()).error();

        assertEquals(expected, error.getStatus().getCode());
        assertEquals(message, error.getStatus().getDescription());
        verifyNoInteractions(invitationService);
    }

    @ParameterizedTest
    @CsvSource({
        "PERMISSION_DENIED, PERMISSION_DENIED, No tienes permisos para realizar esta operación",
        "PERMISSION_DENIED, PERMISSION_DENIED, No tienes permisos para asignar el rol solicitado",
        "INVALID_ARGUMENT,  INVALID_ARGUMENT,  El rol OWNER no puede asignarse mediante invitaciones",
        "INVALID_ARGUMENT,  INVALID_ARGUMENT,  No puede invitarse a sí mismo",
        "ALREADY_EXISTS,    ALREADY_EXISTS,    Ya existe una invitación pendiente para este correo en la empresa",
    })
    void businessRuleErrorsAreMappedWithoutChange(ErrorCode code, Status.Code expected, String message) {
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(ACTOR, "owner@example.com", true));
        when(invitationService.createInvitation(any(), any())).thenThrow(new ServiceException(code, message));

        var error = call(validRequest()).error();

        assertEquals(expected, error.getStatus().getCode());
        assertEquals(message, error.getStatus().getDescription());
    }

    @Test
    void ownerRoleReachesTheBusinessRuleWhichRejectsIt() {
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(ACTOR, "owner@example.com", true));
        when(invitationService.createInvitation(any(), any())).thenThrow(
            new ServiceException(ErrorCode.INVALID_ARGUMENT, "El rol OWNER no puede asignarse mediante invitaciones"));

        var error = call(validRequest().toBuilder().setRole(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_OWNER)
            .build()).error();

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        var command = ArgumentCaptor.forClass(CreateCompanyInvitationCommand.class);
        verify(invitationService).createInvitation(command.capture(), any());
        assertEquals(CompanyRole.OWNER, command.getValue().role(), "The rule lives in CompanyInvitationService");
    }

    @Test
    void persistenceFailureIsInternalWithoutSqlDetails() {
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(ACTOR, "owner@example.com", true));
        when(invitationService.createInvitation(any(), any())).thenThrow(new DataIntegrityViolationException(
            "ERROR: duplicate key value violates unique constraint \"uk_company_invitations_token_hash\" Key (token_hash)=(abc)"));

        var error = call(validRequest()).error();

        assertEquals(Status.Code.INTERNAL, error.getStatus().getCode());
        assertEquals("Error interno del servidor", error.getStatus().getDescription());
    }

    @Test
    void outboxFailureIsInternal() {
        when(resolver.resolve()).thenReturn(new CurrentUserIdentity(ACTOR, "owner@example.com", true));
        when(invitationService.createInvitation(any(), any()))
            .thenThrow(new ServiceException(ErrorCode.INTERNAL, "outbox_events: serialization failed"));

        var error = call(validRequest()).error();

        assertEquals(Status.Code.INTERNAL, error.getStatus().getCode());
        assertEquals("Error interno del servidor", error.getStatus().getDescription());
    }

    @Test
    void malformedRequestsAreRejectedBeforeResolvingIdentity() {
        var error = call(CreateInvitationRequest.newBuilder().setCompanyId(0).setEmail("no-es-correo").setRoleValue(42).build())
            .error();

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        String details = error.getStatus().getDescription();
        assertTrue(details.contains("companyId:") && details.contains("email:") && details.contains("role:"), details);
        verifyNoInteractions(resolver, invitationService);
    }

    private static CreateInvitationRequest validRequest() {
        return CreateInvitationRequest.newBuilder().setCompanyId(10).setEmail("accountant@example.com")
            .setRole(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT).build();
    }

    private static CreatedCompanyInvitation created() {
        return new CreatedCompanyInvitation(INVITATION, 10L, "accountant@example.com", CompanyRole.ACCOUNTANT,
            InvitationStatus.PENDING, ACTOR, CREATED, EXPIRES);
    }

    private RecordingObserver call(CreateInvitationRequest request) {
        var observer = new RecordingObserver();
        grpc.createInvitation(request, observer);
        return observer;
    }

    /** Records the order of the signals to verify there is exactly one termination. */
    private static final class RecordingObserver implements StreamObserver<CompanyInvitationResponse> {
        final List<String> events = new ArrayList<>();
        CompanyInvitationResponse value;
        Throwable failure;

        @Override public void onNext(CompanyInvitationResponse v) { events.add("next"); value = v; }
        @Override public void onError(Throwable t) { events.add("error"); failure = t; }
        @Override public void onCompleted() { events.add("completed"); }

        StatusRuntimeException error() {
            assertEquals(List.of("error"), events, "After onError there is no onNext or onCompleted");
            return assertInstanceOf(StatusRuntimeException.class, failure);
        }
    }
}
