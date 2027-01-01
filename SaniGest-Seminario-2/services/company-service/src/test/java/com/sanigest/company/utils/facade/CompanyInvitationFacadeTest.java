package com.sanigest.company.utils.facade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import com.sanigest.company.client.CurrentUserResolver;
import com.sanigest.company.dtos.command.CreateCompanyInvitationCommand;
import com.sanigest.company.dtos.integration.CurrentUserIdentity;
import com.sanigest.company.dtos.view.CreatedCompanyInvitation;
import com.sanigest.company.enums.permission.CompanyRole;
import com.sanigest.company.service.AcceptInvitationService;
import com.sanigest.company.service.CompanyInvitationService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;

class CompanyInvitationFacadeTest {

    private final CurrentUserResolver resolver = mock(CurrentUserResolver.class);
    private final CompanyInvitationService service = mock(CompanyInvitationService.class);
    private final CompanyInvitationFacade facade = new CompanyInvitationFacade(resolver, service,
        mock(AcceptInvitationService.class), new com.sanigest.company.metrics.InvitationAcceptanceMetrics(new io.micrometer.core.instrument.simple.SimpleMeterRegistry()));
    private final CreateCompanyInvitationCommand command =
        new CreateCompanyInvitationCommand(1L, "x@example.com", CompanyRole.VIEWER);

    @Test
    void resolvesIdentityBeforeDelegatingToTransactionalService() {
        var identity = new CurrentUserIdentity(UUID.randomUUID(), "owner@example.com", true);
        var result = new CreatedCompanyInvitation(UUID.randomUUID(), 1L, "x@example.com", CompanyRole.VIEWER,
            com.sanigest.company.enums.status.InvitationStatus.PENDING, identity.userId(), java.time.Instant.now(),
            java.time.Instant.now().plusSeconds(60));
        when(resolver.resolve()).thenReturn(identity);
        when(service.createInvitation(command, identity)).thenReturn(result);

        assertSame(result, facade.createInvitation(command));

        var inOrder = inOrder(resolver, service);
        inOrder.verify(resolver).resolve();
        inOrder.verify(service).createInvitation(command, identity);
    }

    @ParameterizedTest
    @EnumSource(value = ErrorCode.class, names = {"UNAUTHENTICATED", "PERMISSION_DENIED", "UNAVAILABLE", "DEADLINE_EXCEEDED"})
    void identityErrorsPropagateWithoutTouchingTheDatabase(ErrorCode code) {
        when(resolver.resolve()).thenThrow(new ServiceException(code, "fallo"));

        var exception = assertThrows(ServiceException.class, () -> facade.createInvitation(command));

        assertEquals(code, exception.getCode());
        verifyNoInteractions(service);
    }

    @Test
    void refusesToRunInsideAnOpenTransaction() {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThrows(IllegalStateException.class, () -> facade.createInvitation(command));
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
        verifyNoInteractions(resolver);
        verify(service, never()).createInvitation(any(), any());
    }
}
