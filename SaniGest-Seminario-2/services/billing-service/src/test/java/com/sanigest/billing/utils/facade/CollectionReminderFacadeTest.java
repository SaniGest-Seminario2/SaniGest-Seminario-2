package com.sanigest.billing.utils.facade;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.dtos.view.ReminderSchedule;
import com.sanigest.billing.exceptions.CollectionReminderErrors;
import com.sanigest.billing.service.CollectionReminderService;
import com.sanigest.billing.service.ReminderSettingsService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Permission, plan and the customer's email, before recording the reminder. */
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
    private final ReminderSettingsService settings = mock(ReminderSettingsService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final CollectionReminderFacade facade = new CollectionReminderFacade(users, permissions, senders, customers,
        service, settings, calendar);

    @BeforeEach
    void defaults() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(calendar.today()).thenReturn(TODAY);
        when(senders.forReminders(10, TOKEN)).thenReturn(Optional.of(SENDER));
        when(service.customerOf(10, INVOICE)).thenReturn(CUSTOMER);
    }

    private void customerWithEmail(String email) {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(new InvoiceCustomer(CUSTOMER, "Comercial Duarte SRL", "131000001", true, email)));
    }

    private String rejected() {
        var exception = assertThrows(ServiceException.class, () -> facade.send(10, INVOICE, false, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        verify(service, never()).send(anyLong(), any(), anyBoolean(), any(), any(), any());
        return exception.getMessage();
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
        assertEquals(CollectionReminderErrors.NOT_IN_PLAN, rejected());
        verifyNoInteractions(customers);
    }

    @Test
    void needsTheEmailOfTheCustomer() {
        customerWithEmail(null);
        assertEquals(CollectionReminderErrors.NO_EMAIL, rejected());
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.empty());
        assertEquals(CollectionReminderErrors.NO_EMAIL, rejected());
    }

    @Test
    void automaticRemindersNeedThePlanOnlyToTurnThemOn() {
        when(settings.update(10, List.of(-3, 7), ACTOR, TODAY)).thenReturn(List.of(-3, 7));
        assertEquals(new ReminderSchedule(List.of(-3, 7), true), facade.updateSchedule(10, List.of(-3, 7), TOKEN));

        when(senders.forReminders(10, TOKEN)).thenReturn(Optional.empty());
        var exception = assertThrows(ServiceException.class, () -> facade.updateSchedule(10, List.of(7), TOKEN));
        assertEquals(CollectionReminderErrors.NOT_IN_PLAN, exception.getMessage());
        assertEquals(new ReminderSchedule(List.of(), false), facade.updateSchedule(10, List.of(), TOKEN));
        verify(settings).update(10, List.of(), ACTOR, TODAY);
    }

    @Test
    void onlyTheOfferedDaysAreAccepted() {
        var exception = assertThrows(ServiceException.class, () -> facade.updateSchedule(10, List.of(0, 4), TOKEN));
        assertEquals("days: valueNotAllowedList(values=-3, 0, 3, 7, 15, 30)", exception.getMessage());
        verifyNoInteractions(settings);
    }

    @Test
    void withoutPermissionNothingIsReadOrSent() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions)
            .requirePermission(10, "RECEIVABLES_MANAGE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.send(10, INVOICE, false, TOKEN));
        assertThrows(ServiceException.class, () -> facade.schedule(10, TOKEN));
        assertThrows(ServiceException.class, () -> facade.updateSchedule(10, List.of(), TOKEN));
        verifyNoInteractions(senders, customers, service, settings);
    }
}
