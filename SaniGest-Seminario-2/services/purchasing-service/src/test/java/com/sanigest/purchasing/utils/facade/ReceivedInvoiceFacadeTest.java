package com.sanigest.purchasing.utils.facade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.contract.purchasing.v1.ReceivedInvoiceStatus;
import com.sanigest.contract.purchasing.v1.RespondReceivedInvoiceRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.client.provider.ElectronicReception;
import com.sanigest.purchasing.client.provider.SimulatedReceivedInvoiceProvider;
import com.sanigest.purchasing.enums.type.SimulatedInvoiceKind;
import com.sanigest.purchasing.mappers.ReceivedInvoiceGrpcMapper;
import com.sanigest.purchasing.service.ReceivedInvoiceService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.time.Clock;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** Permissions, simulation and form of the response. */
class ReceivedInvoiceFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final ReceivedInvoiceService service = mock(ReceivedInvoiceService.class);

    private ReceivedInvoiceFacade facade(ElectronicReception reception) {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        grant("DGII_MODULES", "PURCHASES_READ", "PURCHASES_CREATE");
        return new ReceivedInvoiceFacade(users, permissions, service, reception, new BusinessCalendar(Clock.systemUTC()));
    }

    @Test
    void readingAndAnsweringNeedTheirPermission() {
        var facade = facade(new ElectronicReception(null));
        facade.get(10, ID, TOKEN);
        verify(service).get(10, ID);
        facade.respond(10, ID, "No es mía", TOKEN);
        verify(service).respond(10, ID, "No es mía", ACTOR, "Ana");

        grant("DGII_MODULES", "PURCHASES_READ");
        assertThrows(ServiceException.class, () -> facade.respond(10, ID, null, TOKEN));
        assertThrows(ServiceException.class, () -> facade.simulate(10, null, SimulatedInvoiceKind.SUPPLIES, TOKEN));
        verify(service, never()).respond(10, ID, null, ACTOR, "Ana");
        verify(service, never()).receive(anyLong(), any());
    }

    @Test
    void aCompanyOutsideTheDgiiReceivesNoInvoices() {
        var facade = facade(new ElectronicReception(null));
        grant("PURCHASES_READ", "PURCHASES_CREATE");
        assertThrows(ServiceException.class, () -> facade.get(10, ID, TOKEN));
        assertThrows(ServiceException.class, () -> facade.respond(10, ID, null, TOKEN));
        verify(service, never()).get(anyLong(), any());
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), anyCollection(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void simulatesOnlyWithTheSimulatedProvider() {
        var exception = assertThrows(ServiceException.class,
            () -> facade(new ElectronicReception(null)).simulate(10, null, SimulatedInvoiceKind.SUPPLIES, TOKEN));
        assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
        facade(new ElectronicReception(new SimulatedReceivedInvoiceProvider()))
            .simulate(10, null, SimulatedInvoiceKind.SUPPLIES, TOKEN);
        verify(service).receive(eq(10L), any());
    }

    @Test
    void aRejectionNeedsAReasonAndAnApprovalDoesNotAdmitIt() {
        assertNull(rejection(ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_APPROVED, " "));
        assertEquals("Duplicada", rejection(ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_REJECTED, " Duplicada "));
        assertInvalid("reason: requiredWhenRejecting", ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_REJECTED, "");
        assertInvalid("reason: maxCharacters(max=250)",
            ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_REJECTED, "x".repeat(251));
        assertInvalid("reason: reasonOnlyWhenRejecting", ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_APPROVED, "x");
        assertInvalid("decision: Valores: APPROVED, REJECTED", ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_PENDING, "");
        assertInvalid("decision: Valores: APPROVED, REJECTED", ReceivedInvoiceStatus.RECEIVED_INVOICE_STATUS_UNSPECIFIED, "");
    }

    private static String rejection(ReceivedInvoiceStatus decision, String reason) {
        return new ReceivedInvoiceGrpcMapper()
            .toRejection(RespondReceivedInvoiceRequest.newBuilder().setDecision(decision).setReason(reason).build());
    }

    private static void assertInvalid(String expected, ReceivedInvoiceStatus decision, String reason) {
        var exception = assertThrows(ServiceException.class, () -> rejection(decision, reason));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals(expected, exception.getMessage());
    }
}
