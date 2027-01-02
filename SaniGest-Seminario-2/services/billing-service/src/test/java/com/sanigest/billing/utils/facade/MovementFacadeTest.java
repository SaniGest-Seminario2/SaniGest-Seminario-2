package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.dtos.command.SaveMoneyAccountCommand;
import com.sanigest.billing.enums.type.MoneyAccountType;
import com.sanigest.billing.service.MoneyAccountService;
import com.sanigest.billing.service.MovementService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.PermissionDecision;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.company.CompanyServiceClient;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Who queries the money accounts: also whoever only invoices, collects, purchases or pays. */
class MovementFacadeTest {

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyServiceClient company = mock(CompanyServiceClient.class);
    private final MoneyAccountService accounts = mock(MoneyAccountService.class);
    private final MovementService service = mock(MovementService.class);
    private final MovementFacade facade = new MovementFacade(users,
        new CompanyPermissionClient(company), service, mock(BusinessCalendar.class), accounts);

    private String closedThrough = "";

    private void grant(String... permissions) {
        when(company.checkPermissions(any(CheckPermissionsRequest.class), any())).thenAnswer(call -> {
            var response = CheckPermissionsResponse.newBuilder().setClosedThrough(closedThrough);
            for (String asked : call.<CheckPermissionsRequest>getArgument(0).getPermissionsList()) {
                response.addDecisions(PermissionDecision.newBuilder().setPermission(asked)
                    .setAllowed(List.of(permissions).contains(asked)));
            }
            return response.setAllowed(response.getDecisionsList().stream().allMatch(PermissionDecision::getAllowed)).build();
        });
    }

    @Test
    void whoChoosesAnAccountCanListThemWithoutReadingMovements() {
        when(accounts.list(anyLong())).thenReturn(List.of());
        for (String permission : List.of("FINANCE_READ", "INVOICES_CREATE", "PAYMENTS_CREATE", "PURCHASES_CREATE",
                "EXPENSES_CREATE", "PAYABLES_MANAGE")) {
            grant(permission);
            assertEquals(List.of(), facade.listAccounts(10, "Bearer t"));
        }
        grant("INVOICES_CREATE");
        // Choosing an account does not let them see how much it has.
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.listBalances(10, null, null, "Bearer t")).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.cashFlow(10, null, null, "Bearer t")).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.list(new com.sanigest.billing.dtos.query.MovementQuery(10, 0,
                20, "", null, null, null, null, null, null), "Bearer t", movement -> movement)).getCode());
    }

    @Test
    void onlyWhoManagesFinancesSetsTheStartingBalance() {
        grant("FINANCE_READ");
        var command = new com.sanigest.billing.dtos.command.StartingBalanceCommand(10, java.util.UUID.randomUUID(),
            java.math.BigDecimal.ONE, java.time.LocalDate.parse("2027-01-01"));
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.startWith(command, "Bearer t")).getCode());
        verifyNoInteractions(accounts);
    }

    @Test
    void theAuditLogKnowsWhoChangesAnAccount() {
        grant("FINANCE_MANAGE");
        var actor = UUID.randomUUID();
        when(users.resolve("Bearer t")).thenReturn(new CurrentUserIdentity(actor, "Ana"));
        var added = new SaveMoneyAccountCommand(10, null, "Banco", MoneyAccountType.BANK, true);
        facade.saveAccount(added, "Bearer t");
        verify(accounts).create(added, actor);
        var edited = new SaveMoneyAccountCommand(10, UUID.randomUUID(), "Banco", MoneyAccountType.BANK, false);
        facade.saveAccount(edited, "Bearer t");
        verify(accounts).update(edited, actor);
    }

    @Test
    void aClosedMonthDoesNotAcceptStartingBalancesNorVoidedMovements() {
        grant("FINANCE_MANAGE");
        closedThrough = "2026-11-30";
        var id = java.util.UUID.randomUUID();
        var closedDay = java.time.LocalDate.parse("2026-11-30");
        var command = new com.sanigest.billing.dtos.command.StartingBalanceCommand(10, id, java.math.BigDecimal.ONE,
            closedDay.plusDays(1));
        when(accounts.startingDate(10, id)).thenReturn(java.util.Optional.of(closedDay));
        var exception = assertThrows(ServiceException.class, () -> facade.startWith(command, "Bearer t"));
        assertEquals("date: monthClosed(date=30/11/2026)", exception.getMessage());
        verify(accounts, never()).startWith(any(), any(), any());

        var movement = mock(com.sanigest.billing.entity.Movement.class);
        when(movement.getDate()).thenReturn(closedDay);
        when(service.get(10, id)).thenReturn(movement);
        assertEquals(ErrorCode.INVALID_ARGUMENT, assertThrows(ServiceException.class, () -> facade.voidMovement(
            new com.sanigest.billing.dtos.command.VoidMovementCommand(10, id, "x"), "Bearer t")).getCode());
        verify(service, never()).voidMovement(any(), any(), any());

        // A date that cannot be understood never means "nothing closed".
        closedThrough = "30/11/2026";
        assertEquals(ErrorCode.INTERNAL,
            assertThrows(ServiceException.class, () -> facade.startWith(command, "Bearer t")).getCode());
    }

    @Test
    void exportingNeedsBothPermissionsAndVoidingNeedsManage() {
        var query = new com.sanigest.billing.dtos.query.MovementQuery(10, 0, 20, "", null, null, null, null, null, null);
        for (String only : List.of("FINANCE_READ", "REPORTS_EXPORT")) {
            grant(only);
            assertEquals(ErrorCode.PERMISSION_DENIED,
                assertThrows(ServiceException.class, () -> facade.export(query, "Bearer t", List::size)).getCode());
        }
        grant("FINANCE_READ", "REPORTS_EXPORT");
        var id = java.util.UUID.randomUUID();
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, () -> facade.voidMovement(
            new com.sanigest.billing.dtos.command.VoidMovementCommand(10, id, "x"), "Bearer t")).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, () -> facade.attachSupport(
            new com.sanigest.billing.dtos.command.AttachSupportCommand(10, id, "a.pdf", "application/pdf", new byte[1]),
            "Bearer t")).getCode());
        verifyNoInteractions(service);
        facade.export(query, "Bearer t", List::size);
        verify(service).export(any(), any());
    }

    @Test
    void withoutAnyOfThemItIsDenied() {
        grant("INVOICES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.listAccounts(10, "Bearer t")).getCode());
        verifyNoInteractions(accounts);
        verify(company).checkPermissions(any(), any());
    }
}
