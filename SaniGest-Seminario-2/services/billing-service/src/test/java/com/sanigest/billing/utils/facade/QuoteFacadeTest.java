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
import com.sanigest.billing.client.InvoiceSenderClient;
import com.sanigest.billing.dtos.command.QuoteCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.entity.Quote;
import com.sanigest.billing.enums.status.QuoteStatus;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.exceptions.QuoteErrors;
import com.sanigest.billing.exceptions.SaleReferenceErrors;
import com.sanigest.billing.service.QuoteService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Permissions and remote checks of a quote, before writing. */
class QuoteFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID KEY = UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CustomerLookupClient customers = mock(CustomerLookupClient.class);
    private final CatalogProductClient products = mock(CatalogProductClient.class);
    private final InvoiceSenderClient companies = mock(InvoiceSenderClient.class);
    private final QuoteService service = mock(QuoteService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final QuoteFacade facade = new QuoteFacade(users, permissions, customers, products, companies, service,
        calendar);

    @BeforeEach
    void defaults() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(calendar.today()).thenReturn(ISSUE_DATE);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(companies.quotePrefix(10, TOKEN)).thenReturn("PRE-");
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITH_TAX_ID));
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(
            new CatalogItem("Resma", ProductType.PRODUCT, true, null, new BigDecimal("1200.00"))));
        when(products.find(10, SERVICE, TOKEN)).thenReturn(Optional.of(ITEMS.get(SERVICE)));
    }

    private static QuoteCommand values(LocalDate validUntil) {
        return new QuoteCommand(10, CUSTOMER, validUntil, null, lines());
    }

    @Test
    void createsWithTheCatalogPriceAndTheCompanyPrefix() {
        facade.create(values(ISSUE_DATE), KEY, TOKEN);

        verify(permissions).requirePermission(10, "INVOICES_CREATE", TOKEN);
        var saved = ArgumentCaptor.forClass(QuoteCommand.class);
        verify(service).create(saved.capture(), eq("PRE-"), eq(ISSUE_DATE), eq(WITH_TAX_ID), any(), eq(KEY), eq(ACTOR));
        assertEquals(new BigDecimal("1200.00"), saved.getValue().lines().getFirst().unitPrice());
    }

    @Test
    void settingAPriceByHandNeedsItsOwnPermission() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions).requirePermission(10, "PRICES_OVERRIDE", TOKEN);
        var manual = values(ISSUE_DATE).withLines(lines().stream().map(line -> line.withManualPrice(null)).toList());
        assertThrows(ServiceException.class, () -> facade.create(manual, KEY, TOKEN));
        verify(service, never()).create(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void reportsEveryProblemTogether() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.empty());
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.empty());
        var exception = assertThrows(ServiceException.class,
            () -> facade.create(values(ISSUE_DATE.minusDays(1)), KEY, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        for (String expected : new String[] {"customerId: " + SaleReferenceErrors.CUSTOMER_NOT_FOUND,
                "lines[0].productId: " + SaleReferenceErrors.PRODUCT_NOT_FOUND, "validUntil: " + QuoteErrors.PAST_DATE}) {
            assertTrue(exception.getMessage().contains(expected), exception.getMessage());
        }
        verify(service, never()).create(any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void theAuditLogKnowsWhoEditsOrRejects() {
        var open = mock(Quote.class);
        when(open.getStatus()).thenReturn(QuoteStatus.OPEN);
        when(service.get(10, KEY)).thenReturn(open);
        facade.update(KEY, 3, values(ISSUE_DATE), TOKEN);
        verify(service).update(eq(KEY), eq(3L), any(), eq(ISSUE_DATE), eq(WITH_TAX_ID), any(), eq(ACTOR));
        facade.changeStatus(10, KEY, 4, true, TOKEN);
        verify(service).changeStatus(10, KEY, 4, true, ACTOR);
    }

    @Test
    void withoutPermissionNothingIsReadOrWritten() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions)
            .requirePermission(10, "INVOICES_CREATE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.create(values(ISSUE_DATE), KEY, TOKEN));
        assertThrows(ServiceException.class, () -> facade.convert(10, KEY, 0, TOKEN));
        assertThrows(ServiceException.class, () -> facade.changeStatus(10, KEY, 0, true, TOKEN));
        verifyNoInteractions(service, customers, products);
    }
}
