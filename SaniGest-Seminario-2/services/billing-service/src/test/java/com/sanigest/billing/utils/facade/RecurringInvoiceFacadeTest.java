package com.sanigest.billing.utils.facade;

import static com.sanigest.billing.support.Invoices.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.billing.client.CatalogProductClient;
import com.sanigest.billing.client.CustomerLookupClient;
import com.sanigest.billing.dtos.command.RecurringInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.entity.RecurringInvoice;
import com.sanigest.billing.enums.type.IncomeType;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.enums.type.RecurrenceFrequency;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.exceptions.SaleReferenceErrors;
import com.sanigest.billing.scheduler.RecurringInvoiceScheduler;
import com.sanigest.billing.service.RecurringInvoiceService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Permissions and remote checks before writing, and the task that creates the drafts. */
class RecurringInvoiceFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID KEY = UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CustomerLookupClient customers = mock(CustomerLookupClient.class);
    private final CatalogProductClient products = mock(CatalogProductClient.class);
    private final RecurringInvoiceService service = mock(RecurringInvoiceService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final RecurringInvoiceFacade facade = new RecurringInvoiceFacade(users, permissions, customers, products,
        service, calendar);

    @BeforeEach
    void defaults() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(calendar.today()).thenReturn(ISSUE_DATE);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITH_TAX_ID));
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(
            new CatalogItem("Resma", ProductType.PRODUCT, true, null, new BigDecimal("1200.00"))));
        when(products.find(10, SERVICE, TOKEN)).thenReturn(Optional.of(ITEMS.get(SERVICE)));
    }

    private static RecurringInvoiceCommand values(LocalDate next) {
        return new RecurringInvoiceCommand(10, CUSTOMER, RecurrenceFrequency.MONTHLY, next, null, 0, null, lines(),
            IncomeType.RENTAL);
    }

    @Test
    void createsWithTheCatalogPrice() {
        facade.create(values(ISSUE_DATE), KEY, TOKEN);
        verify(permissions).requirePermission(10, "INVOICES_CREATE", TOKEN);
        var saved = ArgumentCaptor.forClass(RecurringInvoiceCommand.class);
        verify(service).create(saved.capture(), eq(WITH_TAX_ID), any(), eq(KEY), eq(ACTOR));
        assertEquals(new BigDecimal("1200.00"), saved.getValue().lines().getFirst().unitPrice());
    }

    @Test
    void settingAPriceByHandNeedsItsOwnPermission() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions).requirePermission(10, "PRICES_OVERRIDE", TOKEN);
        var manual = values(ISSUE_DATE).withLines(lines().stream().map(line -> line.withManualPrice(null)).toList());
        assertThrows(ServiceException.class, () -> facade.create(manual, KEY, TOKEN));
        verify(service, never()).create(any(), any(), any(), any(), any());
    }

    @Test
    void reportsEveryProblemTogether() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.empty());
        when(service.get(10, KEY)).thenReturn(mock(RecurringInvoice.class));
        var exception = assertThrows(ServiceException.class,
            () -> facade.update(KEY, 0, values(ISSUE_DATE.minusDays(1)), TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().contains("customerId: " + SaleReferenceErrors.CUSTOMER_NOT_FOUND),
            exception.getMessage());
        assertTrue(exception.getMessage().contains("nextDate: " + QuoteErrors.PAST_DATE), exception.getMessage());
        verify(service, never()).update(any(), anyLong(), any(), any(), any(), any());
    }

    @Test
    void theAuditLogKnowsWhoEditsOrPauses() {
        when(service.get(10, KEY)).thenReturn(mock(RecurringInvoice.class));
        facade.update(KEY, 3, values(ISSUE_DATE), TOKEN);
        verify(service).update(eq(KEY), eq(3L), any(), eq(WITH_TAX_ID), any(), eq(ACTOR));
        facade.changeStatus(10, KEY, 4, true, TOKEN);
        verify(service).changeStatus(10, KEY, 4, true, ISSUE_DATE, ACTOR);
    }

    @Test
    void withoutPermissionNothingIsReadOrWritten() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions)
            .requirePermission(10, "INVOICES_CREATE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.create(values(ISSUE_DATE), KEY, TOKEN));
        assertThrows(ServiceException.class, () -> facade.update(KEY, 0, values(ISSUE_DATE), TOKEN));
        assertThrows(ServiceException.class, () -> facade.changeStatus(10, KEY, 0, true, TOKEN));
        verifyNoInteractions(service, customers, products);
    }

    @Test
    void oneFailingTemplateDoesNotStopTheOthers() {
        when(service.dueIds(ISSUE_DATE, RecurringInvoiceScheduler.BATCH)).thenReturn(List.of(KEY, ACTOR));
        when(service.createDueDraft(KEY, ISSUE_DATE)).thenThrow(new IllegalStateException("x"));
        when(service.createDueDraft(ACTOR, ISSUE_DATE)).thenReturn(true, true, false);
        new RecurringInvoiceScheduler(service, calendar).createDueDrafts();
        verify(service, times(3)).createDueDraft(ACTOR, ISSUE_DATE);
    }
}
