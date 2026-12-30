package com.sanigest.purchasing.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.client.CompanyPermissionClient;
import com.sanigest.purchasing.client.CurrentUserResolver;
import com.sanigest.purchasing.config.BusinessCalendar;
import com.sanigest.purchasing.dtos.CurrentUserIdentity;
import com.sanigest.purchasing.dtos.ReceptionLineCommand;
import com.sanigest.purchasing.dtos.RegisterReceptionCommand;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Viewing the receipts of goods requires PURCHASES_READ; recording them, PURCHASES_UPDATE. */
class ReceptionFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final LocalDate TODAY = LocalDate.of(2026, 3, 10);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final ReceptionService service = mock(ReceptionService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final ReceptionFacade facade = new ReceptionFacade(users, permissions, service, calendar);

    private static RegisterReceptionCommand command() {
        return new RegisterReceptionCommand(10, ID, TODAY, null, List.of(new ReceptionLineCommand(ID, BigDecimal.ONE)), 0,
            ID);
    }

    private void closedThrough(LocalDate date) {
        when(permissions.requirePermission(anyLong(), any(), any()))
            .thenReturn(new com.sanigest.grpc.company.ClosedMonths(date));
    }

    @Test
    void aReceptionIsNotRegisteredInAClosedMonth() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID));
        closedThrough(TODAY);
        assertThrows(ServiceException.class, () -> facade.register(command(), TOKEN));
        verify(service, never()).register(any(), any(), any(), any());
    }

    @Test
    void eachOperationChecksItsPermission() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID));
        closedThrough(null);
        when(calendar.today()).thenReturn(TODAY);

        facade.list(10, ID, TOKEN);
        verify(permissions).requirePermission(10, "PURCHASES_READ", TOKEN);

        facade.register(command(), TOKEN);
        verify(permissions).requirePermission(10, "PURCHASES_UPDATE", TOKEN);
        verify(service).register(any(), eq(ID), eq("Usuario"), eq(TODAY));
    }

    @Test
    void withoutPermissionNothingIsRegistered() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ID));
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x")).when(permissions)
            .requirePermission(10, "PURCHASES_UPDATE", TOKEN);

        assertThrows(ServiceException.class, () -> facade.register(command(), TOKEN));
        verifyNoInteractions(service);
    }
}
