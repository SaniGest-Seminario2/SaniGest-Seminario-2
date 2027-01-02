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
import com.sanigest.billing.dtos.command.CreateInvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceCommand;
import com.sanigest.billing.dtos.command.InvoiceLineCommand;
import com.sanigest.billing.dtos.command.UpdateInvoiceCommand;
import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.InvoiceMailing;
import com.sanigest.billing.dtos.integration.InvoiceSender;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.view.StockShortage;
import com.sanigest.billing.entity.Invoice;
import com.sanigest.billing.enums.status.InvoiceStatus;
import com.sanigest.billing.enums.type.InvoiceReceiptType;
import com.sanigest.billing.enums.type.PaymentCondition;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.billing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.billing.exceptions.InvoiceErrors;
import com.sanigest.billing.exceptions.SaleReferenceErrors;
import com.sanigest.billing.service.InvoiceService;
import com.sanigest.billing.service.QuoteService;
import com.sanigest.billing.utils.time.BusinessCalendar;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Permissions (INVOICES_*) and remote checks of the customer and the products, before writing. */
class InvoiceFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID KEY = UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d");
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CustomerLookupClient customers = mock(CustomerLookupClient.class);
    private final CatalogProductClient products = mock(CatalogProductClient.class);
    private final InvoiceSenderClient senders = mock(InvoiceSenderClient.class);
    private final InvoiceService service = mock(InvoiceService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final QuoteService quotes = mock(QuoteService.class);
    private final InvoiceFacade facade = new InvoiceFacade(users, permissions, customers, products, senders, service,
        quotes, calendar, new com.sanigest.billing.client.provider.ElectronicInvoicing(null));

    @BeforeEach
    void defaults() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(calendar.today()).thenReturn(ISSUE_DATE);
        closedThrough(null);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITH_TAX_ID));
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(ITEMS.get(PRODUCT)));
        when(products.find(10, SERVICE, TOKEN)).thenReturn(Optional.of(ITEMS.get(SERVICE)));
    }

    private void closedThrough(java.time.LocalDate date) {
        when(permissions.requireGrant(anyLong(), any(), any()))
            .thenReturn(new CompanyPermissionClient.Grant(java.util.Set.of(), new com.sanigest.grpc.company.ClosedMonths(date), 0, false));
    }

    @Test
    void anInvoiceIsNotIssuedInAClosedMonthButTheDraftIsSaved() {
        closedThrough(ISSUE_DATE);
        assertTrue(invalid(InvoiceReceiptType.CONSUMIDOR_FINAL).getMessage().startsWith("issueDate: monthClosed("));
        facade.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CONSUMIDOR_FINAL,
            PaymentCondition.CASH), KEY), TOKEN);

        closedThrough(ISSUE_DATE.minusDays(1));
        facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN);
        verify(service, times(2)).create(any(), any(), any(), any(), any());
    }

    private static CreateInvoiceCommand create(InvoiceReceiptType receiptType) {
        return new CreateInvoiceCommand(invoice(10, InvoiceStatus.ISSUED, receiptType, PaymentCondition.CASH), KEY);
    }

    private ServiceException invalid(InvoiceReceiptType receiptType) {
        var exception = assertThrows(ServiceException.class, () -> facade.create(create(receiptType), TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        verify(service, never()).create(any(), any(), any(), any(), any());
        return exception;
    }

    @Test
    void aDraftFromAQuoteKeepsTheQuotedPriceAndTheRestUsesTheCatalog() {
        var draft = mock(Invoice.class);
        when(draft.getStatus()).thenReturn(InvoiceStatus.DRAFT);
        when(draft.getQuoteId()).thenReturn(KEY);
        when(service.get(10, ID)).thenReturn(draft);
        when(quotes.getQuotedPrices(10, KEY)).thenReturn(java.util.Map.of(PRODUCT, SalePrice.own(new java.math.BigDecimal("900.00"))));

        facade.update(new UpdateInvoiceCommand(ID, 0, invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CASH)), TOKEN);

        var saved = org.mockito.ArgumentCaptor.forClass(UpdateInvoiceCommand.class);
        verify(service).update(saved.capture(), any(), any(), any(), any());
        assertEquals(new java.math.BigDecimal("900.00"), saved.getValue().values().lines().get(0).unitPrice());
        assertEquals(new java.math.BigDecimal("500"), saved.getValue().values().lines().get(1).unitPrice());
    }

    private static InvoiceCommand withManualPrice(String price) {
        var line = new InvoiceLineCommand(PRODUCT, java.math.BigDecimal.ONE, new java.math.BigDecimal(price), java.math.BigDecimal.ZERO,
            new java.math.BigDecimal("18"), false).withManualPrice(null);
        return new InvoiceCommand(10, CUSTOMER, InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CASH, ISSUE_DATE, null, null,
            InvoiceStatus.DRAFT, List.of(line), null, null, null, null);
    }

    @Test
    void aPriceSetByHandIsKeptWithTheOneItReplaces() {
        facade.create(new CreateInvoiceCommand(withManualPrice("850.00"), KEY), TOKEN);

        verify(permissions).requirePermission(10, "PRICES_OVERRIDE", TOKEN);
        var saved = org.mockito.ArgumentCaptor.forClass(CreateInvoiceCommand.class);
        verify(service).create(saved.capture(), any(), any(), any(), any());
        var line = saved.getValue().values().lines().getFirst();
        assertEquals(new java.math.BigDecimal("850.00"), line.unitPrice());
        assertEquals(0, line.originalPrice().compareTo(ITEMS.get(PRODUCT).price()));
    }

    @Test
    void settingTheSamePriceByHandChangesNothing() {
        facade.create(new CreateInvoiceCommand(withManualPrice(ITEMS.get(PRODUCT).price().toPlainString()), KEY), TOKEN);

        var saved = org.mockito.ArgumentCaptor.forClass(CreateInvoiceCommand.class);
        verify(service).create(saved.capture(), any(), any(), any(), any());
        assertFalse(saved.getValue().values().lines().getFirst().manualPrice());
    }

    @Test
    void whoCannotSetPricesStillEditsADraftThatHasThem() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No")).when(permissions).requirePermission(10, "PRICES_OVERRIDE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.create(new CreateInvoiceCommand(withManualPrice("850.00"), KEY), TOKEN));
        verify(service, never()).create(any(), any(), any(), any(), any());

        var values = withManualPrice("850.00");
        var draft = Invoice.create(ID, values.withUnitPrices(java.util.Map.of(PRODUCT, SalePrice.own(new BigDecimal("1000.00")))),
            "FAC-000001", null, WITH_TAX_ID, ITEMS, null, ACTOR);
        when(service.get(10, ID)).thenReturn(draft);
        facade.update(new UpdateInvoiceCommand(ID, 0, values), TOKEN);
        verify(service).update(any(), any(), any(), any(), any());
        assertThrows(ServiceException.class, () -> facade.update(new UpdateInvoiceCommand(ID, 0, withManualPrice("800.00")), TOKEN));
    }

    @Test
    void aRecurringDraftKeepsThePricesItWasCreatedWith() {
        var draft = com.sanigest.billing.entity.Invoice.create(ID, invoice(10, InvoiceStatus.DRAFT,
            InvoiceReceiptType.CREDITO_FISCAL, PaymentCondition.CASH), "FAC-000001", null, WITH_TAX_ID, ITEMS, null, ACTOR);
        var recurring = mock(com.sanigest.billing.entity.RecurringInvoice.class);
        when(recurring.getId()).thenReturn(KEY);
        draft.fromRecurring(recurring);
        when(service.get(10, ID)).thenReturn(draft);
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(
            new CatalogItem("Resma papel carta", ProductType.PRODUCT, true, null, new java.math.BigDecimal("1250.00"))));

        facade.update(new UpdateInvoiceCommand(ID, 0, invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CASH)), TOKEN);

        var saved = org.mockito.ArgumentCaptor.forClass(UpdateInvoiceCommand.class);
        verify(service).update(saved.capture(), any(), any(), any(), any());
        assertEquals(new java.math.BigDecimal("1000.00"), saved.getValue().values().lines().get(0).unitPrice());
    }

    private static final InvoiceCustomer WITH_EMAIL = new InvoiceCustomer(CUSTOMER, "Comercial Duarte SRL",
        WITH_TAX_ID.taxId(), true, "compras@duarte.example");

    @Test
    void issuingRejectsAFutureDateButADraftKeepsIt() {
        when(calendar.today()).thenReturn(ISSUE_DATE.minusDays(1));
        assertEquals("issueDate: dateInFuture", invalid(InvoiceReceiptType.CREDITO_FISCAL).getMessage());

        facade.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CASH), KEY), TOKEN);
        verify(service).create(any(), any(), any(), any(), any());
    }

    @Test
    void issuingSendsTheInvoiceByEmailWhenTheCompanyEnabledItAndTheCustomerHasEmail() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITH_EMAIL));
        var sender = new InvoiceSender("Ferretería Central", "ventas@central.example", true, null);
        when(senders.get(10, TOKEN)).thenReturn(sender);

        facade.create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN);

        verify(service).create(any(), eq(WITH_EMAIL), eq(ITEMS), eq(ACTOR),
            eq(new InvoiceMailing("compras@duarte.example", sender)));
    }

    @Test
    void noEmailWhenTheCompanyDisabledIt() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITH_EMAIL));
        when(senders.get(10, TOKEN)).thenReturn(new InvoiceSender("Ferretería Central", null, false, null));

        facade.create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN);

        verify(service).create(any(), eq(WITH_EMAIL), eq(ITEMS), eq(ACTOR), isNull());
    }

    @Test
    void aReceiptTheCompanyDoesNotIssueIsRejectedOnlyWhenIssuing() {
        when(senders.get(10, TOKEN)).thenReturn(
            new InvoiceSender("Ferretería Central", null, false, null, null, false, null, java.util.Set.of("B02", "B15"), null));

        assertEquals("receiptType: " + InvoiceErrors.RECEIPT_NOT_ENABLED, invalid(InvoiceReceiptType.CREDITO_FISCAL).getMessage());
        facade.create(create(InvoiceReceiptType.GUBERNAMENTAL), TOKEN);
        facade.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CASH), KEY), TOKEN);
        verify(service, times(2)).create(any(), any(), any(), any(), any());
    }

    @Test
    void companyIsNotQueriedForADraft() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITH_EMAIL));
        facade.create(new CreateInvoiceCommand(invoice(10, InvoiceStatus.DRAFT, InvoiceReceiptType.CREDITO_FISCAL,
            PaymentCondition.CASH), KEY), TOKEN);

        verify(senders, never()).get(anyLong(), any());
    }

    @Test
    void anElectronicCompanyIssuesWithItsTaxIdOnlyWhenThereIsAProvider() {
        when(senders.get(10, TOKEN)).thenReturn(new InvoiceSender("Ferretería Central", null, false, null, "131000009", true));
        var captor = org.mockito.ArgumentCaptor.forClass(CreateInvoiceCommand.class);

        facade.create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN);
        new InvoiceFacade(users, permissions, customers, products, senders, service, quotes, calendar,
            new com.sanigest.billing.client.provider.ElectronicInvoicing(mock(com.sanigest.billing.client.provider.ElectronicInvoiceProvider.class)))
            .create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN);

        // With or without electronic invoicing, the invoice stores who issues it.
        verify(service, org.mockito.Mockito.times(2)).create(captor.capture(), any(), any(), any(), any());
        assertEquals(java.util.Arrays.asList(null, "131000009"),
            captor.getAllValues().stream().map(CreateInvoiceCommand::electronicIssuer).toList());
        captor.getAllValues().forEach(command -> {
            assertEquals("Ferretería Central", command.issuer().name());
            assertEquals("131000009", command.issuer().taxId());
        });
    }

    @Test
    void unitPriceComesFromTheCatalogNotFromTheRequest() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(
            new CatalogItem("Resma papel carta", ProductType.PRODUCT, true, null, new java.math.BigDecimal("1250.00"))));
        var tampered = create(InvoiceReceiptType.CREDITO_FISCAL).values().withUnitPrices(
            java.util.Map.of(PRODUCT, SalePrice.own(new java.math.BigDecimal("1.00")), SERVICE, SalePrice.own(new java.math.BigDecimal("1.00"))));

        facade.create(new CreateInvoiceCommand(tampered, KEY), TOKEN);

        var captor = org.mockito.ArgumentCaptor.forClass(CreateInvoiceCommand.class);
        verify(service).create(captor.capture(), any(), any(), any(), any());
        var lines = captor.getValue().values().lines();
        assertEquals(0, lines.get(0).unitPrice().compareTo(new java.math.BigDecimal("1250.00")));
        assertEquals(0, lines.get(1).unitPrice().compareTo(new java.math.BigDecimal("500")));
        // The rest of the line (discount included) is the user's.
        assertEquals(0, lines.get(0).discountPercent().compareTo(new java.math.BigDecimal("10")));
    }

    @Test
    void thePriceListOfTheCustomerDecidesThePriceOfItsItemsAndTheLineKeepsWhichOne() {
        var wholesale = new SalePrice(new java.math.BigDecimal("900.00"), ID, "Mayoristas");
        when(products.findListPrices(eq(10L), eq(WITH_TAX_ID), eq(ISSUE_DATE), any(), eq(TOKEN)))
            .thenReturn(java.util.Map.of(PRODUCT, wholesale));

        facade.create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN);

        var captor = org.mockito.ArgumentCaptor.forClass(CreateInvoiceCommand.class);
        verify(service).create(captor.capture(), any(), any(), any(), any());
        var lines = captor.getValue().values().lines();
        assertEquals(wholesale, new SalePrice(lines.get(0).unitPrice(), lines.get(0).priceListId(), lines.get(0).priceListName()));
        assertEquals(new SalePrice(lines.get(1).unitPrice(), null, null),
            new SalePrice(lines.get(1).unitPrice(), lines.get(1).priceListId(), lines.get(1).priceListName()));
    }

    @Test
    void askingForThePricesOfACustomerRequiresInvoicing() {
        var prices = java.util.Map.of(PRODUCT, new SalePrice(new java.math.BigDecimal("900.00"), ID, "Mayoristas"));
        var quantities = java.util.Map.of(PRODUCT, java.math.BigDecimal.TEN);
        when(products.findListPrices(10, WITH_TAX_ID, ISSUE_DATE, quantities, TOKEN)).thenReturn(prices);

        assertEquals(prices, facade.findListPrices(10, CUSTOMER, ISSUE_DATE, quantities, TOKEN));

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requirePermission(10, "INVOICES_CREATE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.findListPrices(10, CUSTOMER, ISSUE_DATE, quantities, TOKEN));
    }

    @Test
    void itemWithoutCatalogPriceIsNotSaved() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(
            new CatalogItem("Resma papel carta", ProductType.PRODUCT, true)));
        var exception = assertThrows(ServiceException.class,
            () -> facade.create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN));
        assertEquals(ErrorCode.INTERNAL, exception.getCode());
        verify(service, never()).create(any(), any(), any(), any(), any());
    }

    @Test
    void createsWithTheCheckedCustomerAndProducts() {
        var created = mock(Invoice.class);
        when(service.create(any(), eq(WITH_TAX_ID), eq(ITEMS), eq(ACTOR), isNull())).thenReturn(created);

        assertSame(created, facade.create(create(InvoiceReceiptType.CREDITO_FISCAL), TOKEN));
        verify(permissions).requireGrant(10, "INVOICES_CREATE", TOKEN);
    }

    @Test
    void resendingHasItsOwnPermission() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requirePermission(10, "INVOICES_RESEND", TOKEN);

        assertThrows(ServiceException.class, () -> facade.resend(10, UUID.randomUUID(), TOKEN));
        verifyNoInteractions(customers, service);
    }

    @Test
    void creationWithoutPermissionStopsBeforeAnyLookup() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requireGrant(10, "INVOICES_CREATE", TOKEN);

        assertThrows(ServiceException.class, () -> facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN));
        verifyNoInteractions(customers, products);
    }

    @Test
    void aReusedKeyReturnsTheExistingInvoiceWithoutLookups() {
        var existing = mock(Invoice.class);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.of(existing));

        assertSame(existing, facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN));
        verifyNoInteractions(customers, products);
        verify(service, never()).create(any(), any(), any(), any(), any());
    }

    @Test
    void taxCreditRequiresTheCustomerTaxId() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITHOUT_TAX_ID));

        var exception = invalid(InvoiceReceiptType.CREDITO_FISCAL);
        assertEquals("receiptType: " + InvoiceErrors.TAX_ID_REQUIRED, exception.getMessage());
    }

    @Test
    void finalConsumerAcceptsACustomerWithoutTaxId() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.of(WITHOUT_TAX_ID));

        facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN);
        verify(service).create(any(), eq(WITHOUT_TAX_ID), eq(ITEMS), eq(ACTOR), isNull());
    }

    @Test
    void rejectsAMissingOrInactiveCustomer() {
        when(customers.find(10, CUSTOMER, TOKEN)).thenReturn(Optional.empty());
        assertEquals("customerId: " + SaleReferenceErrors.CUSTOMER_NOT_FOUND,
            invalid(InvoiceReceiptType.CONSUMIDOR_FINAL).getMessage());

        when(customers.find(10, CUSTOMER, TOKEN))
            .thenReturn(Optional.of(new InvoiceCustomer(CUSTOMER, "Inactivo", null, false)));
        assertEquals("customerId: " + SaleReferenceErrors.CUSTOMER_INACTIVE,
            invalid(InvoiceReceiptType.CONSUMIDOR_FINAL).getMessage());
    }

    @Test
    void reportsEachInvalidProductOnItsLines() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.empty());
        when(products.find(10, SERVICE, TOKEN))
            .thenReturn(Optional.of(new CatalogItem("Viejo", ProductType.SERVICE, false)));

        var exception = invalid(InvoiceReceiptType.CONSUMIDOR_FINAL);
        assertTrue(exception.getMessage().contains("lines[0].productId: " + SaleReferenceErrors.PRODUCT_NOT_FOUND),
            exception.getMessage());
        assertTrue(exception.getMessage().contains("lines[1].productId: " + SaleReferenceErrors.PRODUCT_INACTIVE),
            exception.getMessage());
    }

    @Test
    void anItemWithVariantsIsNotSold() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogItem("Camiseta", ProductType.PRODUCT, true, null,
            new BigDecimal("100.00"), "UNIT", false, false, null, null, null, true)));
        assertTrue(invalid(InvoiceReceiptType.CONSUMIDOR_FINAL).getMessage()
            .contains("lines[0].productId: " + SaleReferenceErrors.PRODUCT_HAS_VARIANTS));
    }

    // === Stock when issuing ===

    @Test
    void issuingRejectsAProductWithoutEnoughStock() {
        // The line asks for 2 units.
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("1.5")));

        var exception = invalid(InvoiceReceiptType.CONSUMIDOR_FINAL);
        assertEquals("lines[0].quantity: " + InvoiceErrors.INSUFFICIENT_STOCK.formatted("1.5"), exception.getMessage());
    }

    @Test
    void outOfStockProductCannotBeIssued() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("0")));

        var exception = invalid(InvoiceReceiptType.CONSUMIDOR_FINAL);
        assertEquals("lines[0].quantity: " + InvoiceErrors.INSUFFICIENT_STOCK.formatted("0"), exception.getMessage());
    }

    @Test
    void issuingAllowsExactStockAndUntrackedProducts() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("2.0000")));
        facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN);

        // Without stock tracking (stock null): it is not limited.
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(ITEMS.get(PRODUCT)));
        facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN);

        verify(service, times(2)).create(any(), any(), any(), any(), any());
    }

    @Test
    void stockIsCheckedAgainstTheSumOfAllLinesOfTheProduct() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("3")));
        var lines = new java.util.ArrayList<>(lines());
        lines.add(lines.getFirst()); // 2 + 2 = 4 > 3
        var values = new com.sanigest.billing.dtos.command.InvoiceCommand(10, CUSTOMER, InvoiceReceiptType.CONSUMIDOR_FINAL,
            PaymentCondition.CASH, ISSUE_DATE, null, null, InvoiceStatus.ISSUED, lines,
            com.sanigest.billing.support.Invoices.paid(10), null, null, null);

        var exception = assertThrows(ServiceException.class,
            () -> facade.create(new CreateInvoiceCommand(values, KEY), TOKEN));
        assertTrue(exception.getMessage().contains("lines[0].quantity"), exception.getMessage());
        assertTrue(exception.getMessage().contains("lines[2].quantity"), exception.getMessage());
    }

    // === Stock reservation when issuing ===

    private static final UUID WAREHOUSE = UUID.fromString("0b7e1d52-6a3c-4f18-9d24-5c8e7f1a2b3c");

    private static final UUID RESERVATION = com.sanigest.billing.messaging.outbox.InvoiceStockOutbox.reservationId(
        create(InvoiceReceiptType.CONSUMIDOR_FINAL).invoiceId());

    private void failWriting(RuntimeException error) {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("5")));
        when(service.create(any(), any(), any(), any(), any())).thenThrow(error);
    }

    @Test
    void issuingReservesTheStockBeforeWritingAndKeepsIt() {
        when(products.requireWarehouse(10, null, TOKEN)).thenReturn(WAREHOUSE);
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("5")));
        facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN);

        var order = inOrder(products, service);
        order.verify(products).reserve(eq(10L), eq(RESERVATION), eq(WAREHOUSE),
            argThat(demands -> demands.size() == 1 && demands.get(PRODUCT).quantity()
                .compareTo(new java.math.BigDecimal("2")) == 0), eq(TOKEN));
        // The default warehouse is stored too: it may change before a credit note.
        order.verify(service).create(argThat(command -> WAREHOUSE.equals(command.values().warehouseId())), any(), any(),
            any(), any());
        verify(products, never()).release(anyLong(), any(), any());
    }

    @Test
    void stockTakenByAnotherSaleRejectsTheInvoice() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("5")));
        when(products.reserve(anyLong(), any(), any(), any(), any()))
            .thenReturn(List.of(new StockShortage(PRODUCT, null, new java.math.BigDecimal("1.0000"), false)));

        var exception = invalid(InvoiceReceiptType.CONSUMIDOR_FINAL);
        assertEquals("lines[0].quantity: " + InvoiceErrors.INSUFFICIENT_STOCK.formatted("1"), exception.getMessage());
    }

    /** Two lines of a lot, one of another, and one that leaves it to the catalog. */
    @Test
    void theChosenLotsAreReservedAndItsProblemsGoOnTheirLines() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(byLot("20")));
        var command = withLots(InvoiceStatus.ISSUED, "MAY", "JUN", "MAY", null);
        when(products.reserve(anyLong(), any(), any(), any(), any())).thenReturn(List.of(
            new StockShortage(PRODUCT, "MAY", new java.math.BigDecimal("3.0000"), false),
            new StockShortage(PRODUCT, "JUN", java.math.BigDecimal.ZERO, true)));

        var exception = assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertEquals("lines[0].quantity: insufficientStock(available=3); lines[1].lot: lotExpired;"
            + " lines[2].quantity: insufficientStock(available=3)", exception.getMessage());
        verify(products).reserve(anyLong(), any(), any(),
            argThat(demands -> demands.get(PRODUCT).quantity().intValueExact() == 8
            && demands.get(PRODUCT).lots().get("MAY").intValueExact() == 4 && demands.get(PRODUCT).lots().get("JUN")
            .intValueExact() == 2), any());
        verify(service, never()).create(any(), any(), any(), any(), any());
    }

    @Test
    void onlyAProductByLotCanChooseOneAndItIsNeverSoldWithoutHavingIt() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("20")));
        var exception = assertThrows(ServiceException.class,
            () -> facade.create(withLots(InvoiceStatus.DRAFT, null, "MAY"), TOKEN));
        assertEquals("lines[1].lot: lotNotTracked", exception.getMessage());

        when(permissions.requireGrant(anyLong(), any(), any()))
            .thenReturn(new CompanyPermissionClient.Grant(java.util.Set.of(), new com.sanigest.grpc.company.ClosedMonths(null), 0, true));
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(byLot("1")));
        exception = assertThrows(ServiceException.class,
            () -> facade.create(withLots(InvoiceStatus.ISSUED, "MAY"), TOKEN));
        assertEquals("lines[0].quantity: insufficientStock(available=1)", exception.getMessage());
    }

    /** A line of 2 units for each lot. */
    private static CreateInvoiceCommand withLots(InvoiceStatus status, String... lots) {
        var lines = java.util.Arrays.stream(lots).map(lot -> lines().getFirst().withLot(lot)).toList();
        return new CreateInvoiceCommand(new com.sanigest.billing.dtos.command.InvoiceCommand(10, CUSTOMER, InvoiceReceiptType.CONSUMIDOR_FINAL,
            PaymentCondition.CASH, ISSUE_DATE, null, null, status, lines,
            status == InvoiceStatus.ISSUED ? com.sanigest.billing.support.Invoices.paid(10) : null, null, null, null), KEY);
    }

    @Test
    void anIssuedLineSaysASerialForEachUnitAndNoOtherLineRepeatsIt() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(serialized("9")));
        assertEquals("lines[0].serials: serialsMustMatch(quantity=2); lines[1].serials: serialRepeated(serial=S1)",
            rejected(withSerials(InvoiceStatus.ISSUED, List.of("S1"), List.of("S1", "S2"))));
        assertEquals("lines[1].serials: serialRepeated(serial=S1)",
            rejected(withSerials(InvoiceStatus.DRAFT, List.of("S1"), List.of("S1"))));
        // A draft can still lack them.
        facade.create(withSerials(InvoiceStatus.DRAFT, List.of(), List.of("S1")), TOKEN);
        verify(service).create(any(), any(), any(), any(), any());
        verify(products, never()).reserve(anyLong(), any(), any(), any(), any());

        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("9")));
        assertEquals("lines[0].serials: serialNotTracked", rejected(withSerials(InvoiceStatus.DRAFT, List.of("S1"))));
    }

    /** Each one is reserved as a lot of a single unit. */
    @Test
    void theSerialsAreReservedAndTheOneThatIsGoneIsSaidOnItsLine() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(serialized("9")));
        when(products.reserve(anyLong(), any(), any(), any(), any()))
            .thenReturn(List.of(new StockShortage(PRODUCT, "S3", java.math.BigDecimal.ZERO, false)));

        assertEquals("lines[1].serials: serialNotAvailable(serial=S3)",
            rejected(withSerials(InvoiceStatus.ISSUED, List.of("S1", "S2"), List.of("S3", "S4"))));
        verify(products).reserve(anyLong(), any(), any(),
            argThat(demands -> demands.get(PRODUCT).quantity().intValueExact() == 4
            && demands.get(PRODUCT).lots().keySet().equals(java.util.Set.of("S1", "S2", "S3", "S4"))
            && demands.get(PRODUCT).lots().values().stream().allMatch(java.math.BigDecimal.ONE::equals)), any());
        verify(service, never()).create(any(), any(), any(), any(), any());
    }

    private String rejected(CreateInvoiceCommand command) {
        return assertThrows(ServiceException.class, () -> facade.create(command, TOKEN)).getMessage();
    }

    /** A line of 2 units for each list. */
    @SafeVarargs
    private static CreateInvoiceCommand withSerials(InvoiceStatus status, List<String>... serials) {
        var lines = java.util.Arrays.stream(serials).map(line -> lines().getFirst().withSerials(line)).toList();
        return new CreateInvoiceCommand(new com.sanigest.billing.dtos.command.InvoiceCommand(10, CUSTOMER, InvoiceReceiptType.CONSUMIDOR_FINAL,
            PaymentCondition.CASH, ISSUE_DATE, null, null, status, lines,
            status == InvoiceStatus.ISSUED ? com.sanigest.billing.support.Invoices.paid(10) : null, null, null, null), KEY);
    }

    /** Units at 100.00, also sold in boxes of 12. */
    private static CatalogItem inBoxes(String stock, boolean serialized) {
        return new CatalogItem("Agua", ProductType.PRODUCT, true, new BigDecimal(stock), new BigDecimal("100.00"), "UNIT", false, serialized,
            null, null, null, false, java.util.Map.of("BOX", new BigDecimal("12")));
    }

    private static InvoiceLineCommand in(String unit, String quantity) {
        return new InvoiceLineCommand(PRODUCT, new BigDecimal(quantity), BigDecimal.ONE, BigDecimal.ZERO, new BigDecimal("18"), false)
            .withUnit(unit, BigDecimal.ONE);
    }

    private static InvoiceCommand of(InvoiceStatus status, InvoiceLineCommand... lines) {
        return cash(10, status).withLines(List.of(lines));
    }

    @Test
    void aBoxCostsAndTakesWhatItHolds() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(inBoxes("27", false)));
        facade.create(new CreateInvoiceCommand(of(InvoiceStatus.ISSUED, in("BOX", "2"), in("UNIT", "1"), in(null, "2")), KEY), TOKEN);

        var saved = org.mockito.ArgumentCaptor.forClass(CreateInvoiceCommand.class);
        verify(service).create(saved.capture(), any(), any(), any(), any());
        var lines = saved.getValue().values().lines();
        assertEquals(List.of(new BigDecimal("1200.00"), new BigDecimal("100.00"), new BigDecimal("100.00")),
            lines.stream().map(InvoiceLineCommand::unitPrice).toList());
        assertEquals(List.of(new BigDecimal("12"), BigDecimal.ONE, BigDecimal.ONE), lines.stream().map(InvoiceLineCommand::unitFactor).toList());
        // The price lists and the stock look at the 27 units.
        var units = java.util.Map.of(PRODUCT, new BigDecimal("27.0000"));
        verify(products).findListPrices(eq(10L), any(), any(), eq(units), eq(TOKEN));
        verify(products).reserve(eq(10L), any(), any(), eq(java.util.Map.of(PRODUCT,
            new com.sanigest.billing.dtos.integration.StockDemand(units.get(PRODUCT), java.util.Map.of()))), eq(TOKEN));
    }

    @Test
    void theStockLeftIsSaidInTheUnitOfTheLine() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(inBoxes("20", false)));
        assertEquals("lines[0].quantity: insufficientStock(available=1.6666); lines[1].quantity: insufficientStock(available=20)",
            rejected(new CreateInvoiceCommand(of(InvoiceStatus.ISSUED, in("BOX", "2"), in("UNIT", "1")), KEY)));
    }

    @Test
    void aBoxHasASerialNumberForEachUnit() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(inBoxes("20", true)));
        assertEquals("lines[0].serials: serialsMustMatch(quantity=12)",
            rejected(new CreateInvoiceCommand(of(InvoiceStatus.ISSUED, in("BOX", "1").withSerials(List.of("S1"))), KEY)));
    }

    @Test
    void aUnitTheItemIsNotSoldInIsRejected() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogItem("Cinta", ProductType.PRODUCT, true, null,
            new BigDecimal("100.00"), "METER", false, false, null, null, null, false, java.util.Map.of("PACKAGE", new BigDecimal("0.1")))));
        assertEquals("lines[0].unit: unitNotSold; lines[1].quantity: greaterThan(min=0)",
            rejected(new CreateInvoiceCommand(of(InvoiceStatus.DRAFT, in("BOX", "1"), in("PACKAGE", "0.0001")), KEY)));
    }

    /** A quoted box keeps its price; if the draft changes it to units, they cost their part. */
    @Test
    void aQuotedPriceIsHonoredInEveryUnit() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(inBoxes("50", false)));
        var quoted = com.sanigest.billing.entity.embeddable.InvoiceLine.of(
            new InvoiceLineCommand(PRODUCT, BigDecimal.ONE, new BigDecimal("1000.00"), BigDecimal.ZERO, BigDecimal.ZERO, false)
                .withUnit("BOX", new BigDecimal("12")), inBoxes("50", false));
        var draft = mock(Invoice.class);
        when(draft.getStatus()).thenReturn(InvoiceStatus.DRAFT);
        when(draft.getQuoteId()).thenReturn(KEY);
        when(service.get(10, ID)).thenReturn(draft);
        when(quotes.getQuotedPrices(10, KEY)).thenReturn(com.sanigest.billing.entity.embeddable.InvoiceLine.prices(List.of(quoted)));

        facade.update(new UpdateInvoiceCommand(ID, 0, of(InvoiceStatus.DRAFT, in("BOX", "1"), in("UNIT", "1"))), TOKEN);

        var saved = org.mockito.ArgumentCaptor.forClass(UpdateInvoiceCommand.class);
        verify(service).update(saved.capture(), any(), any(), any(), any());
        assertEquals(List.of("1000.00", "83.33"), saved.getValue().values().lines().stream().map(line -> line.unitPrice().toPlainString()).toList());
    }

    private static CatalogItem serialized(String stock) {
        return new CatalogItem("Laptop", ProductType.PRODUCT, true, new java.math.BigDecimal(stock),
            new java.math.BigDecimal("1000.00"), "UNIT", false, true, null);
    }

    private static CatalogItem byLot(String stock) {
        return new CatalogItem("Leche", ProductType.PRODUCT, true, new java.math.BigDecimal(stock),
            new java.math.BigDecimal("1000.00"), "UNIT", true);
    }

    @Test
    void aFailedWriteReleasesTheStockAndKeepsTheOriginalError() {
        var original = new ServiceException(ErrorCode.INVALID_ARGUMENT, "ncf");
        failWriting(original);
        doThrow(new ServiceException(ErrorCode.UNAVAILABLE, "x")).when(products).release(anyLong(), any(), any());

        assertSame(original, assertThrows(ServiceException.class,
            () -> facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN)));
        verify(products).release(10, RESERVATION, TOKEN);
    }

    @Test
    void aDuplicateSubmissionDoesNotReleaseTheStockOfTheWinner() {
        var winner = mock(Invoice.class);
        when(winner.getStatus()).thenReturn(InvoiceStatus.ISSUED);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty()).thenReturn(Optional.of(winner));
        failWriting(new DuplicateIdempotencyKeyException(
            new org.springframework.dao.DataIntegrityViolationException("x")));

        assertSame(winner, facade.create(create(InvoiceReceiptType.CONSUMIDOR_FINAL), TOKEN));
        verify(products, never()).release(anyLong(), any(), any());
    }

    @Test
    void draftsAreNotLimitedByStock() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("0")));
        var draft = new CreateInvoiceCommand(cash(10, InvoiceStatus.DRAFT), KEY);

        facade.create(draft, TOKEN);
        verify(service).create(any(), any(), any(), any(), any());
        verify(products, never()).reserve(anyLong(), any(), any(), any(), any());
    }

    private static CatalogItem tracked(String stock) {
        return new CatalogItem("Resma papel carta", ProductType.PRODUCT, true, new java.math.BigDecimal(stock),
            new java.math.BigDecimal("1000.00"));
    }

    @Test
    void readingRequiresInvoicesRead() {
        facade.get(10, ID, TOKEN);

        verify(permissions).requirePermission(10, "INVOICES_READ", TOKEN);
        verify(service).get(10, ID);
    }

    private static final com.sanigest.billing.dtos.query.InvoiceQuery QUERY =
        new com.sanigest.billing.dtos.query.InvoiceQuery(10, 0, 20, null, null, null, null, null, null);

    private void grant(String... granted) {
        when(permissions.grantedPermissions(10, java.util.Set.of("INVOICES_READ", "SALES_READ"), TOKEN))
            .thenReturn(java.util.Set.of(granted));
    }

    @Test
    void listIncludesTheCompanyTotalsOnlyWithSalesRead() {
        grant("INVOICES_READ", "SALES_READ");
        facade.list(QUERY, TOKEN, invoice -> invoice);
        verify(service).list(eq(QUERY), eq(true), any());

        grant("INVOICES_READ");
        facade.list(QUERY, TOKEN, invoice -> invoice);
        verify(service).list(eq(QUERY), eq(false), any());
    }

    @Test
    void salesReadAloneDoesNotListInvoices() {
        grant("SALES_READ");
        var exception = assertThrows(ServiceException.class, () -> facade.list(QUERY, TOKEN, invoice -> invoice));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        verifyNoInteractions(service);
    }

    @Test
    void editingRequiresInvoicesCreateAndRejectsAnIssuedInvoiceBeforeLookups() {
        var issued = mock(Invoice.class);
        when(issued.getStatus()).thenReturn(InvoiceStatus.ISSUED);
        when(service.get(10, ID)).thenReturn(issued);
        var command = new UpdateInvoiceCommand(ID, 3, cash(10, InvoiceStatus.ISSUED));

        var exception = assertThrows(ServiceException.class, () -> facade.update(command, TOKEN));

        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        verify(permissions).requireGrant(10, "INVOICES_CREATE", TOKEN);
        verifyNoInteractions(customers, products);
    }

    @Test
    void aWarehouseTheCompanyCannotUseRejectsTheInvoiceAndReservesNothing() {
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(tracked("5")));
        when(products.requireWarehouse(10, WAREHOUSE, TOKEN))
            .thenThrow(new ServiceException(ErrorCode.INVALID_ARGUMENT, "warehouseId: x"));
        var command = create(InvoiceReceiptType.CONSUMIDOR_FINAL);
        var values = command.values().withWarehouse(WAREHOUSE);

        assertThrows(ServiceException.class, () -> facade.create(new CreateInvoiceCommand(values, KEY), TOKEN));
        verify(products, never()).reserve(anyLong(), any(), any(), any(), any());
        verify(service, never()).create(any(), any(), any(), any(), any());
    }
}
