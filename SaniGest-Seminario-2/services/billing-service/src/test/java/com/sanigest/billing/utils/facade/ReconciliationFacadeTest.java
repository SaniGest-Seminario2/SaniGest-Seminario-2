package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.command.StatementRow;
import com.sanigest.billing.dtos.view.ReconciliationPeriod;
import com.sanigest.billing.exceptions.ReconciliationErrors;
import com.sanigest.billing.service.ReconciliationService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.contract.company.v1.CheckPermissionsRequest;
import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.contract.company.v1.InvoiceSenderResponse;
import com.sanigest.contract.company.v1.PermissionDecision;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.company.CompanyServiceClient;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

/** Who reconciles and on which plan. */
class ReconciliationFacadeTest {

    private static final String AUTH = "Bearer t";
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final UUID ID = UUID.randomUUID();
    private static final ReconciliationPeriod PERIOD = new ReconciliationPeriod(10, ID, TODAY.withDayOfMonth(1), TODAY);

    private final CompanyServiceClient company = mock(CompanyServiceClient.class);
    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final ReconciliationService service = mock(ReconciliationService.class);
    private final ReconciliationFacade facade = new ReconciliationFacade(users, new CompanyPermissionClient(company),
        new InvoiceSenderClient(company), service, calendar);

    @BeforeEach
    void setUp() {
        when(calendar.today()).thenReturn(TODAY);
        var actor = new CurrentUserIdentity(UUID.randomUUID(), "Ana");
        when(users.resolve(any())).thenReturn(actor);
    }

    private void given(boolean included, String... permissions) {
        // A closed month does not prevent reconciling.
        when(company.checkPermissions(any(CheckPermissionsRequest.class), any())).thenAnswer(call -> {
            var response = CheckPermissionsResponse.newBuilder().setClosedThrough("2027-01-31");
            for (String asked : call.<CheckPermissionsRequest>getArgument(0).getPermissionsList()) {
                response.addDecisions(PermissionDecision.newBuilder().setPermission(asked)
                    .setAllowed(List.of(permissions).contains(asked)));
            }
            return response.setAllowed(response.getDecisionsList().stream().allMatch(PermissionDecision::getAllowed)).build();
        });
        when(company.getInvoiceSender(any(), any())).thenReturn(InvoiceSenderResponse.newBuilder().setBankReconciliation(included).build());
    }

    private static StatementRow row(String date, String description, String amount) {
        return new StatementRow(LocalDate.parse(date), description, null, new BigDecimal(amount), 0);
    }

    private static ServiceException failure(Executable action) {
        return assertThrows(ServiceException.class, action);
    }

    @Test
    void readingIsNotEnoughToChangeAnything() {
        given(true, "FINANCE_READ");
        facade.get(PERIOD, null, 0, 20, AUTH);
        facade.pendingMovements(PERIOD, "", 0, 20, AUTH);
        for (Executable change : List.<Executable>of(
                () -> facade.importAll(10, ID, List.of(row("2027-01-02", "Depósito", "1")), true, AUTH),
                () -> facade.reconcile(10, ID, ID, Set.of(ID), AUTH), () -> facade.reconcileSuggested(PERIOD, AUTH),
                () -> facade.undo(10, ID, ID, AUTH), () -> facade.deletePending(PERIOD, AUTH))) {
            assertEquals(ErrorCode.PERMISSION_DENIED, failure(change).getCode());
        }
        verify(service).get(PERIOD, null, 0, 20);
        verify(service).pendingMovements(PERIOD, "", 0, 20);
        verifyNoMoreInteractions(service);
    }

    @Test
    void withoutThePlanItIsOnlyPossibleToReadUndoAndDelete() {
        given(false, "FINANCE_READ", "FINANCE_MANAGE");
        assertFalse(facade.get(PERIOD, null, 0, 20, AUTH).included());
        for (Executable change : List.<Executable>of(
                () -> facade.importAll(10, ID, List.of(row("2027-01-02", "Depósito", "1")), false, AUTH),
                () -> facade.reconcile(10, ID, ID, Set.of(ID), AUTH), () -> facade.reconcileSuggested(PERIOD, AUTH))) {
            assertEquals(ReconciliationErrors.NOT_IN_PLAN, failure(change).getMessage());
        }
        facade.undo(10, ID, ID, AUTH);
        facade.deletePending(PERIOD, AUTH);
        verify(service).undo(10, ID, ID);
        verify(service).deletePending(PERIOD);
    }

    @Test
    void normalizesRowsAndReportsEveryProblemWithItsPosition() {
        given(true, "FINANCE_MANAGE");
        facade.importAll(10, ID, List.of(row("2027-01-02", "  Depósito\u00A0  en   caja ", "1.5")), false, AUTH);
        verify(service).importAll(eq(10L), eq(ID), eq(List.of(new StatementRow(LocalDate.parse("2027-01-02"), "Depósito en caja", "",
            new BigDecimal("1.50"), 1))), any(), eq(false));

        assertEquals("rows[0].amount: notZero; rows[1].date: dateInFuture; rows[1].description: required; rows[2].amount: maxDecimals(max=2)",
            failure(() -> facade.importAll(10, ID, List.of(row("2027-01-02", "a", "0.00"), row("2027-01-26", " ", "1"),
                row("2027-01-02", "a", "1.005")), false, AUTH)).getMessage());
        verify(service).importAll(anyLong(), any(), any(), any(), anyBoolean());
    }
}
