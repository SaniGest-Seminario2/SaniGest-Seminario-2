package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.command.OpeningReceivable;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.exceptions.OpeningReceivableErrors;
import com.sanigest.billing.service.OpeningReceivableService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Permissions, rules of each row and customer lookup, before writing. */
class OpeningReceivableFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final InvoiceCustomer DUARTE = customer("Comercial Duarte SRL", "131000001");
    private static final InvoiceCustomer ANA = customer("Ana Pérez", null);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CustomerLookupClient customers = mock(CustomerLookupClient.class);
    private final OpeningReceivableService service = mock(OpeningReceivableService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final OpeningReceivableFacade facade = new OpeningReceivableFacade(users, permissions, customers, service, calendar);

    @BeforeEach
    void defaults() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(calendar.today()).thenReturn(TODAY);
    }

    private static InvoiceCustomer customer(String name, String taxId) {
        return new InvoiceCustomer(UUID.randomUUID(), name, taxId, true);
    }

    private static OpeningReceivable row(String taxId, String name) {
        return row(taxId, name, "A-1", "2026-11-10", null, "100", null);
    }

    private static OpeningReceivable row(String taxId, String name, String number, String issued, String due, String balance,
            String itbis) {
        return new OpeningReceivable(taxId, name, number, issued == null ? null : LocalDate.parse(issued),
            due == null ? null : LocalDate.parse(due), balance == null ? null : new BigDecimal(balance),
            itbis == null ? null : new BigDecimal(itbis));
    }

    private String rejected(OpeningReceivable... rows) {
        var exception = assertThrows(ServiceException.class, () -> facade.importAll(10, List.of(rows), true, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        verifyNoInteractions(service);
        return exception.getMessage();
    }

    @Test
    void findsEachCustomerByDocumentOrByName() {
        when(customers.findAll(10, List.of("131000001"), List.of("ana pérez"), TOKEN)).thenReturn(List.of(ANA, DUARTE));

        facade.importAll(10, List.of(row("1-31-00000-1", "Otro nombre"), row(null, " ana pérez ")), false, TOKEN);

        verify(permissions).requirePermission(10, "RECEIVABLES_MANAGE", TOKEN);
        verify(service).importAll(eq(10L), argThat(rows -> rows.getFirst().dueDate().equals(LocalDate.parse("2026-11-10"))
            && rows.getFirst().balance().equals(new BigDecimal("100.00"))), eq(List.of(DUARTE, ANA)), eq(ACTOR), eq(false));
    }

    @Test
    void aCustomerThatIsMissingOrAmbiguousIsReportedInItsRow() {
        when(customers.findAll(anyLong(), any(), any(), any())).thenReturn(List.of(ANA, customer("ANA PÉREZ", "00113918205")));

        assertEquals("rows[0].customerTaxId: " + OpeningReceivableErrors.UNKNOWN_TAX_ID + "; rows[1].customerName: "
            + OpeningReceivableErrors.AMBIGUOUS_NAME + "; rows[2].customerName: " + OpeningReceivableErrors.UNKNOWN_NAME,
            rejected(row("131000001", null), row(null, "Ana Pérez"), row(null, "Nadie")));
    }

    @Test
    void everyInvalidFieldIsReportedBeforeAnyRemoteCall() {
        assertEquals("rows[0].balance: required; rows[0].customerName: openingCustomerRequired; rows[0].issueDate: required; rows[0].number: required; rows[1].balance: greaterThan(min=0); rows[1].dueDate: beforeInvoiceDate; rows[1].issueDate: dateInFuture; rows[1].number: maxCharacters(max=20); rows[2].balance: maxDecimals(max=2); rows[2].itbis: notOverBalanceDue",
            rejected(row(" ", "", null, null, null, null, null),
                row(null, "Ana", "x".repeat(21), "2027-01-26", "2027-01-25", "0", null),
                row(null, "Ana", "A-1", "2027-01-25", null, "10.001", "11")));
        verifyNoInteractions(users, permissions, customers);
    }

    @Test
    void withoutPermissionNothingIsReadOrWritten() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions)
            .requirePermission(10, "RECEIVABLES_MANAGE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.importAll(10, List.of(row(null, "Ana")), false, TOKEN));
        assertThrows(ServiceException.class, () -> facade.delete(10, UUID.randomUUID(), TOKEN));
        verifyNoInteractions(customers, service);
    }
}
