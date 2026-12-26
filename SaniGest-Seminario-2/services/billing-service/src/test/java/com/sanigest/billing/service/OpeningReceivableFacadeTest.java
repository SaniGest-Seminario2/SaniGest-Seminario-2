package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CurrentUserIdentity;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.OpeningReceivable;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Permisos, reglas de cada fila y búsqueda de los clientes, antes de escribir. */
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
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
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
        var e = assertThrows(ServiceException.class, () -> facade.importAll(10, List.of(rows), true, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        verifyNoInteractions(service);
        return e.getMessage();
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

        assertEquals("rows[0].customerTaxId: " + OpeningReceivableFacade.UNKNOWN_TAX_ID + "; rows[1].customerName: "
            + OpeningReceivableFacade.AMBIGUOUS_NAME + "; rows[2].customerName: " + OpeningReceivableFacade.UNKNOWN_NAME,
            rejected(row("131000001", null), row(null, "Ana Pérez"), row(null, "Nadie")));
    }

    @Test
    void everyInvalidFieldIsReportedBeforeAnyRemoteCall() {
        assertEquals("rows[0].balance: Es obligatorio; rows[0].customerName: Indica el cliente o su cédula o RNC; "
            + "rows[0].issueDate: Es obligatorio; rows[0].number: Es obligatorio; "
            + "rows[1].balance: Debe ser mayor que 0; rows[1].dueDate: No puede ser anterior a la fecha de la factura; "
            + "rows[1].issueDate: No puede ser posterior a hoy; rows[1].number: Debe tener como máximo 20 caracteres; "
            + "rows[2].balance: Debe tener como máximo 2 decimales; rows[2].itbis: No puede superar el saldo pendiente",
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
