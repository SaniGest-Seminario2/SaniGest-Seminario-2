package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.PermissionDecision;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.grpc.company.CompanyServiceClient;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Quién consulta las cuentas de dinero: también quien solo factura, cobra, compra o paga. */
class MovementFacadeTest {

    private final CompanyServiceClient company = mock(CompanyServiceClient.class);
    private final MoneyAccountService accounts = mock(MoneyAccountService.class);
    private final MovementService service = mock(MovementService.class);
    private final MovementFacade facade = new MovementFacade(mock(CurrentUserResolver.class),
        new CompanyPermissionClient(company), service, mock(BusinessCalendar.class), accounts);

    private void grant(String... permissions) {
        when(company.checkPermissions(any(CheckPermissionsRequest.class), any())).thenAnswer(call -> {
            var response = CheckPermissionsResponse.newBuilder();
            for (String asked : call.<CheckPermissionsRequest>getArgument(0).getPermissionsList()) {
                response.addDecisions(PermissionDecision.newBuilder().setPermission(asked)
                    .setAllowed(List.of(permissions).contains(asked)));
            }
            return response.build();
        });
    }

    @Test
    void whoChoosesAnAccountCanListThemWithoutReadingMovements() {
        when(accounts.list(anyLong())).thenReturn(List.of());
        for (String permission : List.of("FINANCE_READ", "INVOICES_CREATE", "PAYMENTS_CREATE", "PURCHASES_CREATE",
                "EXPENSES_CREATE", "PAYABLES_MANAGE")) {
            grant(permission);
            assertEquals(List.of(), facade.accounts(10, "Bearer t"));
        }
        grant("INVOICES_CREATE");
        // Elegir una cuenta no da a ver cuánto tiene.
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.balances(10, null, null, "Bearer t")).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.cashFlow(10, null, null, "Bearer t")).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.list(new com.sanigest.billing.dtos.MovementQuery(10, 0,
                20, "", null, null, null, null, null, null), "Bearer t", m -> m)).getCode());
    }

    @Test
    void onlyWhoManagesFinancesSetsTheStartingBalance() {
        grant("FINANCE_READ");
        var command = new com.sanigest.billing.dtos.StartingBalanceCommand(10, java.util.UUID.randomUUID(),
            java.math.BigDecimal.ONE, java.time.LocalDate.parse("2027-01-01"));
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.startWith(command, "Bearer t")).getCode());
        verifyNoInteractions(accounts);
    }

    @Test
    void exportingNeedsBothPermissionsAndVoidingNeedsManage() {
        var query = new com.sanigest.billing.dtos.MovementQuery(10, 0, 20, "", null, null, null, null, null, null);
        for (String only : List.of("FINANCE_READ", "REPORTS_EXPORT")) {
            grant(only);
            assertEquals(ErrorCode.PERMISSION_DENIED,
                assertThrows(ServiceException.class, () -> facade.export(query, "Bearer t", List::size)).getCode());
        }
        grant("FINANCE_READ", "REPORTS_EXPORT");
        var id = java.util.UUID.randomUUID();
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, () -> facade.voidMovement(
            new com.sanigest.billing.dtos.VoidMovementCommand(10, id, "x"), "Bearer t")).getCode());
        assertEquals(ErrorCode.PERMISSION_DENIED, assertThrows(ServiceException.class, () -> facade.attach(
            new com.sanigest.billing.dtos.AttachSupportCommand(10, id, "a.pdf", "application/pdf", new byte[1]),
            "Bearer t")).getCode());
        verifyNoInteractions(service);
        facade.export(query, "Bearer t", List::size);
        verify(service).export(any(), any());
    }

    @Test
    void withoutAnyOfThemItIsDenied() {
        grant("INVOICES_READ");
        assertEquals(ErrorCode.PERMISSION_DENIED,
            assertThrows(ServiceException.class, () -> facade.accounts(10, "Bearer t")).getCode());
        verifyNoInteractions(accounts);
        verify(company).checkPermissions(any(), any());
    }
}
