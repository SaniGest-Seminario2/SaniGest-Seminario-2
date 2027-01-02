package com.sanigest.company.grpc;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.command.AcceptCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.AcceptedCompanyInvitation;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.enums.status.InvitationStatus;
import com.sanigest.company.enums.status.MembershipStatus;
import com.sanigest.company.exceptions.InvitationStateException;
import com.sanigest.company.mappers.CompanyInvitationGrpcMapper;
import com.sanigest.company.metrics.InvitationAcceptanceMetrics;
import com.sanigest.company.service.AcceptInvitationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.company.service.CompanyService;
import com.sanigest.company.utils.facade.CompanyInvitationFacade;
import com.sanigest.contract.company.v1.AcceptInvitationRequest;
import com.sanigest.contract.company.v1.AcceptInvitationResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.stub.StreamObserver;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import jakarta.validation.Validation;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.QueryTimeoutException;

/**
 * AcceptInvitation in the gRPC layer: real facade (identity outside the transaction, metrics) with the resolver
 * and AcceptInvitationService simulated. The business rules are tested against PostgreSQL in
 * {@code AcceptInvitationGrpcIntegrationTest}; here, translation, codes and single termination.
 */
class CompanyGrpcServiceAcceptInvitationTest {

    private static final String TOKEN = "Ab-_0123456789abcdefghijklmnopqrstuvwxyzABC";
    private static final UUID USER = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID INVITATION = UUID.fromString("7b52d0d8-13dc-40a3-a227-784ce970de01");
    private static final UUID MEMBERSHIP = UUID.fromString("c76aa160-a12f-40ec-a93c-b305fc93dd01");
    private static final Instant ACCEPTED_AT = Instant.parse("2026-12-14T16:00:00Z");
    private static final CurrentUserIdentity IDENTITY = new CurrentUserIdentity(USER, "accountant@example.com", true);

    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);
    private final CompanyInvitationService invitationService = mock(CompanyInvitationService.class);
    private final AcceptInvitationService acceptService = mock(AcceptInvitationService.class);
    private final CompanyService companyService = mock(CompanyService.class);
    private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
    private final CompanyGrpcService grpc;

    CompanyGrpcServiceAcceptInvitationTest() {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            grpc = new CompanyGrpcService(companyService, factory.getValidator(), resolver,
                new CompanyInvitationFacade(resolver, invitationService, acceptService, new InvitationAcceptanceMetrics(meters)),
                new CompanyInvitationGrpcMapper(), org.mockito.Mockito.mock(com.sanigest.company.utils.facade.CompanyManagementFacade.class), new com.sanigest.company.mappers.CompanyManagementGrpcMapper());
        }
    }

    @Test
    void acceptsWithTheResolvedInternalUserAndMapsTheResponse() {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), eq(IDENTITY))).thenReturn(accepted(MembershipStatus.ACTIVE, false));

        var observer = call(validRequest());

        assertEquals(List.of("next", "completed"), observer.events);
        var response = observer.value;
        assertEquals(INVITATION.toString(), response.getInvitationId());
        assertEquals(MEMBERSHIP.toString(), response.getMembershipId());
        assertEquals(10L, response.getCompanyId());
        assertEquals(USER.toString(), response.getUserId(), "Internal UUID, not the Keycloak sub");
        assertEquals(com.sanigest.contract.company.v1.CompanyRole.COMPANY_ROLE_ACCOUNTANT, response.getRole());
        assertEquals(com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_ACTIVE, response.getMembershipStatus());
        assertEquals(com.sanigest.contract.company.v1.InvitationStatus.INVITATION_STATUS_ACCEPTED, response.getInvitationStatus());
        assertEquals(ACCEPTED_AT.getEpochSecond(), response.getAcceptedAt().getSeconds());

        var command = ArgumentCaptor.forClass(AcceptCompanyInvitationCommand.class);
        var order = inOrder(resolver, acceptService);
        order.verify(resolver).resolveWithTokenEmail();
        order.verify(acceptService).acceptInvitation(command.capture(), eq(IDENTITY));
        assertEquals(INVITATION, command.getValue().invitationId());
        assertEquals(TOKEN, command.getValue().token(), "The token reaches the service intact");
        verify(resolver, never()).resolve();
        verifyNoInteractions(companyService, invitationService);
        assertEquals(1.0, meters.get(InvitationAcceptanceMetrics.SUCCESS).tag("replayed", "false").counter().count());
    }

    @Test
    void idempotentReplayIsOkAndReportsTheCurrentMembershipStatus() {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), any())).thenReturn(accepted(MembershipStatus.SUSPENDED, true));

        var observer = call(validRequest());

        assertEquals(List.of("next", "completed"), observer.events);
        assertEquals(com.sanigest.contract.company.v1.MembershipStatus.MEMBERSHIP_STATUS_SUSPENDED,
            observer.value.getMembershipStatus(), "A suspended membership is not presented as ACTIVE");
        assertEquals(1.0, meters.get(InvitationAcceptanceMetrics.SUCCESS).tag("replayed", "true").counter().count());
    }

    @Test
    void responseNeverCarriesSecrets() {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), any())).thenReturn(accepted(MembershipStatus.ACTIVE, false));

        String text = call(validRequest()).value.toString();

        assertFalse(text.contains(TOKEN));
        for (String forbidden : new String[] {"token", "hash", "cipher", "nonce", "key", "email"}) {
            assertFalse(text.toLowerCase().contains(forbidden), forbidden);
        }
    }

    @ParameterizedTest
    @CsvSource({
        "UNAUTHENTICATED,   UNAUTHENTICATED,   Authentication required",
        "PERMISSION_DENIED, PERMISSION_DENIED, The account is not active",
        "PERMISSION_DENIED, PERMISSION_DENIED, The email address is not verified",
        "PERMISSION_DENIED, PERMISSION_DENIED, The email of the session does not match the profile",
        "NOT_FOUND,         NOT_FOUND,         User profile not found",
        "UNAVAILABLE,       UNAVAILABLE,       The users service is not available",
        "DEADLINE_EXCEEDED, DEADLINE_EXCEEDED, The users service did not answer in time",
    })
    void identityErrorsArePreservedAndTheUseCaseIsNotInvoked(ErrorCode code, Status.Code expected, String message) {
        when(resolver.resolveWithTokenEmail()).thenThrow(new ServiceException(code, message));

        var error = call(validRequest()).error();

        assertEquals(expected, error.getStatus().getCode());
        assertEquals(message, error.getStatus().getDescription());
        verifyNoInteractions(acceptService);
        assertEquals(1.0, meters.get(InvitationAcceptanceMetrics.FAILURE).tag("code", code.name()).counter().count());
    }

    @ParameterizedTest
    @CsvSource({
        // Nonexistent, wrong token and different recipient: the same error.
        "PERMISSION_DENIED, PERMISSION_DENIED, The invitation is not valid or belongs to another account",
        "ALREADY_EXISTS,    ALREADY_EXISTS,    Already a member of this company",
        "ALREADY_EXISTS,    ALREADY_EXISTS,    The invitation was already accepted",
        "ALREADY_EXISTS,    ALREADY_EXISTS,    The invitation was changed by another operation",
        "PERMISSION_DENIED, PERMISSION_DENIED, The membership in this company is not active",
    })
    void businessRuleErrorsAreMappedWithoutChange(ErrorCode code, Status.Code expected, String message) {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), any())).thenThrow(new ServiceException(code, message));

        var error = call(validRequest()).error();

        assertEquals(expected, error.getStatus().getCode());
        assertEquals(message, error.getStatus().getDescription());
        if (code == ErrorCode.ALREADY_EXISTS) {
            assertEquals(1.0, meters.get(InvitationAcceptanceMetrics.CONFLICT).counter().count());
        }
    }

    @ParameterizedTest
    @EnumSource(value = InvitationStateException.Reason.class, names = {"EXPIRED", "REVOKED"})
    void expiredOrRevokedInvitationsUseTheEstablishedStateCode(InvitationStateException.Reason reason) {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), any())).thenThrow(new InvitationStateException(reason));

        var error = call(validRequest()).error();

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode(), "Catalog without FAILED_PRECONDITION");
    }

    @Test
    void persistenceFailureIsInternalWithoutSqlDetails() {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), any())).thenThrow(new DataIntegrityViolationException(
            "ERROR: duplicate key value violates unique constraint \"x\" Key (token_hash)=(abc)"));

        var error = call(validRequest()).error();

        assertEquals(Status.Code.INTERNAL, error.getStatus().getCode());
        assertEquals("Internal server error", error.getStatus().getDescription());
        assertEquals(1.0, meters.get(InvitationAcceptanceMetrics.FAILURE).tag("code", "INTERNAL").counter().count());
    }

    @Test
    void databaseTimeoutIsInternal() {
        when(resolver.resolveWithTokenEmail()).thenReturn(IDENTITY);
        when(acceptService.acceptInvitation(any(), any())).thenThrow(new QueryTimeoutException("lock timeout"));

        assertEquals(Status.Code.INTERNAL, call(validRequest()).error().getStatus().getCode());
    }

    @Test
    void malformedRequestsAreRejectedBeforeResolvingIdentity() {
        var error = call(AcceptInvitationRequest.newBuilder().setInvitationId("x").setToken("corto").build()).error();

        assertEquals(Status.Code.INVALID_ARGUMENT, error.getStatus().getCode());
        String details = error.getStatus().getDescription();
        assertTrue(details.contains("invitationId:") && details.contains("token:"), details);
        assertFalse(details.contains("corto"), "It does not repeat the received token");
        verifyNoInteractions(resolver, acceptService);
    }

    @Test
    void doesNotPublishEventsOrSendEmails() {
        // The gRPC service has no outbox, Kafka or email dependencies: only the facade and the mapper.
        for (var field : CompanyGrpcService.class.getDeclaredFields()) {
            String type = field.getType().getName().toLowerCase();
            assertFalse(type.contains("outbox") || type.contains("kafka") || type.contains("mail"), type);
        }
        // The acceptance only records the invitation's closing in the outbox (same transaction, without the token): it
        // never publishes to Kafka, sends email or encrypts. The only outbox collaborator allowed is
        // InvitationDeliveryOutbox.
        for (var field : AcceptInvitationService.class.getDeclaredFields()) {
            if (field.getType() == com.sanigest.company.messaging.outbox.InvitationDeliveryOutbox.class) {
                continue;
            }
            String type = field.getType().getName().toLowerCase();
            assertFalse(type.contains("outbox") || type.contains("kafka") || type.contains("mail") || type.contains("encryption"), type);
        }
    }

    private static AcceptInvitationRequest validRequest() {
        return AcceptInvitationRequest.newBuilder().setInvitationId(INVITATION.toString()).setToken(TOKEN).build();
    }

    private static AcceptedCompanyInvitation accepted(MembershipStatus status, boolean replayed) {
        return new AcceptedCompanyInvitation(INVITATION, MEMBERSHIP, 10L, USER, CompanyRole.ACCOUNTANT, status,
            InvitationStatus.ACCEPTED, ACCEPTED_AT, replayed);
    }

    private RecordingObserver call(AcceptInvitationRequest request) {
        var observer = new RecordingObserver();
        grpc.acceptInvitation(request, observer);
        return observer;
    }

    /** Records the order of the signals to verify there is exactly one termination. */
    private static final class RecordingObserver implements StreamObserver<AcceptInvitationResponse> {
        final List<String> events = new ArrayList<>();
        AcceptInvitationResponse value;
        Throwable failure;

        @Override public void onNext(AcceptInvitationResponse response) { events.add("next"); value = response; }
        @Override public void onError(Throwable throwable) { events.add("error"); failure = throwable; }
        @Override public void onCompleted() { events.add("completed"); }

        StatusRuntimeException error() {
            assertEquals(List.of("error"), events, "After onError there is no onNext or onCompleted");
            return assertInstanceOf(StatusRuntimeException.class, failure);
        }
    }
}
