package com.sanigest.billing.service;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.billing.client.CompanyPermissionClient;
import com.sanigest.billing.client.CurrentUserResolver;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.billing.dtos.CurrentUserIdentity;
import com.sanigest.billing.dtos.InvoiceCustomer;
import com.sanigest.billing.dtos.InvoiceMailing;
import com.sanigest.billing.dtos.InvoiceSender;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Permiso, plan y correo del cliente, antes de anotar el recordatorio. */
class CollectionReminderFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID INVOICE = UUID.randomUUID();
    private static final UUID CUSTOMER = UUID.randomUUID();
    private static final LocalDate TODAY = LocalDate.parse("2027-01-25");
    private static final InvoiceSender SENDER = new InvoiceSender("Ferretería Central", null, false, null, "131000009", false);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final InvoiceSenderClient senders = mock(InvoiceSenderClient.class);
    private final CustomerLookupClient customers = mock(CustomerLookupClient.class);
    private final CollectionReminderService service = mock(CollectionReminderService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final CollectionReminderFacade facade = new CollectionReminderFacade(users, permissions, senders, customers,
        service, calendar);

    @BeforeEach
    void defaults() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
        when(calendar.today()).thenReturn(TODAY);
        when(senders.forReminders(10, TOKEN)).thenReturn(Optional.of(SENDER));
        when(service.customerOf(10, INVOICE)).thenReturn(CUSTOMER);
    }

    private void customerWithEmail(String email) {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(new InvoiceCustomer(CUSTOMER, "Comercial Duarte SRL", "131000001", true, email)));
    }

    private String rejected() {
        var e = assertThrows(ServiceException.class, () -> facade.send(10, INVOICE, false, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        verify(service, never()).send(anyLong(), any(), anyBoolean(), any(), any(), any());
        return e.getMessage();
    }

    @Test
    void sendsToTheEmailOfTheCustomerCard() {
        customerWithEmail("compras@duarte.example");
        facade.send(10, INVOICE, true, TOKEN);
        verify(permissions).requirePermission(10, "RECEIVABLES_MANAGE", TOKEN);
        verify(service).send(10, INVOICE, true, new InvoiceMailing("compras@duarte.example", SENDER), ACTOR, TODAY);
    }

    @Test
    void needsAPlanThatIncludesIt() {
        when(senders.forReminders(10, TOKEN)).thenReturn(Optional.empty());
        assertEquals(CollectionReminderFacade.NOT_IN_PLAN, rejected());
        verifyNoInteractions(customers);
    }

    @Test
    void needsTheEmailOfTheCustomer() {
        customerWithEmail(null);
        assertEquals(CollectionReminderFacade.NO_EMAIL, rejected());
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.empty());
        assertEquals(CollectionReminderFacade.NO_EMAIL, rejected());
    }

    @Test
    void withoutPermissionNothingIsReadOrSent() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions)
            .requirePermission(10, "RECEIVABLES_MANAGE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.send(10, INVOICE, false, TOKEN));
        verifyNoInteractions(senders, customers, service);
    }
}
