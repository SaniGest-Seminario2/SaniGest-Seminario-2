package com.sanigest.purchasing.utils.facade;

import static com.sanigest.purchasing.support.PurchaseCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.client.CatalogProductClient;
import com.sanigest.purchasing.dtos.command.CreatePurchaseCommand;
import com.sanigest.purchasing.dtos.command.PurchaseLineCommand;
import com.sanigest.purchasing.dtos.command.UpdatePurchaseCommand;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;
import com.sanigest.purchasing.dtos.query.PurchaseQuery;
import com.sanigest.purchasing.entity.Purchase;
import com.sanigest.purchasing.enums.sort.PurchaseSort;
import com.sanigest.purchasing.enums.status.PurchaseStatus;
import com.sanigest.purchasing.enums.status.ReceptionStatus;
import com.sanigest.purchasing.enums.type.PaymentCondition;
import com.sanigest.purchasing.enums.type.PurchaseType;
import com.sanigest.purchasing.exceptions.DuplicateIdempotencyKeyException;
import com.sanigest.purchasing.service.PurchaseService;
import com.sanigest.purchasing.utils.time.BusinessCalendar;

import java.math.BigDecimal;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Permissions per type: purchases and assets with PURCHASES_*, expenses with EXPENSES_*. */
class PurchaseFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID SUPPLIER = UUID.fromString("3f2504e0-4f89-41d3-9a0c-0305e82c3301");
    private static final UUID WAREHOUSE = UUID.fromString("0b7e1d52-6a3c-4f18-9d24-5c8e7f1a2b3c");
    private static final UUID KEY = UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d");
    private static final UUID ID = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final CatalogProductClient products = mock(CatalogProductClient.class);
    private final PurchaseService service = mock(PurchaseService.class);
    private final BusinessCalendar calendar = mock(BusinessCalendar.class);
    private final PurchaseFacade facade = new PurchaseFacade(users, permissions, products, service, calendar);

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
        when(calendar.today()).thenReturn(DATE);
        when(permissions.requirePermission(anyLong(), any(), any())).thenAnswer(call -> closed);
    }

    private com.sanigest.grpc.company.ClosedMonths closed = com.sanigest.grpc.company.ClosedMonths.NONE;

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), anyCollection(), eq(TOKEN))).thenReturn(Set.of(granted));
        when(permissions.requestGrant(eq(10L), anyCollection(), eq(TOKEN)))
            .thenReturn(new CompanyPermissionClient.Grant(Set.of(granted), closed, 0, false));
    }

    private static PurchaseQuery query(PurchaseType type) {
        return new PurchaseQuery(10, 0, 20, "", type, null, null, null, PurchaseSort.DOCUMENT_DATE_DESC, null);
    }

    private static Purchase stored(PurchaseType type, PurchaseStatus status) {
        var purchase = mock(Purchase.class);
        when(purchase.getType()).thenReturn(type);
        when(purchase.getStatus()).thenReturn(status);
        return purchase;
    }

    @Test
    void expenseCreationRequiresExpensesCreate() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());

        facade.create(new CreatePurchaseCommand(expense(10, SUPPLIER, PurchaseStatus.REGISTERED), KEY), TOKEN);

        verify(permissions).requirePermission(10, "EXPENSES_CREATE", TOKEN);
        verify(service).create(any(), eq(Map.of()), eq(ACTOR));
        verifyNoInteractions(products);
    }

    @Test
    void registeringRejectsAFutureDocumentDate() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(calendar.today()).thenReturn(DATE.minusDays(1));

        var exception = assertThrows(ServiceException.class, () -> facade.create(
            new CreatePurchaseCommand(expense(10, SUPPLIER, PurchaseStatus.REGISTERED), KEY), TOKEN));
        assertEquals("documentDate: dateInFuture", exception.getMessage());

        facade.create(new CreatePurchaseCommand(expense(10, SUPPLIER, PurchaseStatus.DRAFT), KEY), TOKEN);
        verify(service).create(any(), any(), any());
    }

    @Test
    void nothingIsRegisteredInAClosedMonthButADraftIsSaved() {
        closed = new com.sanigest.grpc.company.ClosedMonths(DATE);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        var exception = assertThrows(ServiceException.class, () -> facade.create(
            new CreatePurchaseCommand(expense(10, SUPPLIER, PurchaseStatus.REGISTERED), KEY), TOKEN));
        assertTrue(exception.getMessage().startsWith("documentDate: monthClosed("), exception.getMessage());

        var draft = stored(PurchaseType.EXPENSE, PurchaseStatus.DRAFT);
        when(service.get(10, ID)).thenReturn(draft);
        grant("EXPENSES_UPDATE");
        assertThrows(ServiceException.class, () -> facade.update(
            new UpdatePurchaseCommand(ID, 0, expense(10, SUPPLIER, PurchaseStatus.REGISTERED)), TOKEN));
        verify(service, never()).update(any(), any(), any());

        facade.create(new CreatePurchaseCommand(expense(10, SUPPLIER, PurchaseStatus.DRAFT), KEY), TOKEN);
        verify(service).create(any(), any(), any());
    }

    @Test
    void purchaseCreationChecksEachProductInTheCatalog() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogProduct("Papel", true, true)));

        facade.create(new CreatePurchaseCommand(purchase(10, SUPPLIER, PurchaseStatus.DRAFT, PaymentCondition.CASH),
            KEY), TOKEN);

        verify(permissions).requirePermission(10, "PURCHASES_CREATE", TOKEN);
        verify(service).create(any(), eq(Map.of(PRODUCT, new CatalogProduct("Papel", true, true))), eq(ACTOR));
    }

    @Test
    void aLineTakesFromTheCatalogWhatItsUnitHolds() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogProduct("Agua", true, true, false, false, null, false, "UNIT",
            Map.of("BOX", new BigDecimal("12")))));
        var base = purchase(10, SUPPLIER, PurchaseStatus.DRAFT, PaymentCondition.CASH);
        var line = base.lines().getFirst();
        facade.create(new CreatePurchaseCommand(base.withLines(List.of(line.withUnit("BOX", BigDecimal.ONE), line.withUnit("UNIT", BigDecimal.ONE),
            line)), KEY), TOKEN);

        var saved = org.mockito.ArgumentCaptor.forClass(CreatePurchaseCommand.class);
        verify(service).create(saved.capture(), any(), any());
        assertEquals(List.of(new BigDecimal("12"), BigDecimal.ONE, BigDecimal.ONE),
            saved.getValue().values().lines().stream().map(PurchaseLineCommand::unitFactor).toList());

        var exception = assertThrows(ServiceException.class, () -> facade.create(new CreatePurchaseCommand(base.withLines(List.of(line,
            line.withUnit("PACKAGE", BigDecimal.ONE))), KEY), TOKEN));
        assertEquals("lines[1].unit: unitNotPurchased", exception.getMessage());
    }

    @Test
    void servicesAndInactiveProductsAreRejectedOnTheirLine() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogProduct("Asesoría", false, true)));
        var command = new CreatePurchaseCommand(purchase(10, SUPPLIER, PurchaseStatus.DRAFT, PaymentCondition.CASH),
            KEY);

        var exception = assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals("lines[0].productId: notAProduct", exception.getMessage());

        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.empty());
        exception = assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertEquals("lines[0].productId: productNotFound", exception.getMessage());

        when(products.find(10, PRODUCT, TOKEN))
            .thenReturn(Optional.of(new CatalogProduct("Camiseta", true, true, false, false, null, true)));
        exception = assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertEquals("lines[0].productId: productHasVariants", exception.getMessage());
        verify(service, never()).create(any(), any(), any());
    }

    @Test
    void reusedIdempotencyKeyReturnsTheExistingRecordWithoutWriting() {
        var existing = stored(PurchaseType.PURCHASE, PurchaseStatus.REGISTERED);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.of(existing));

        var result = facade.create(new CreatePurchaseCommand(
            purchase(10, SUPPLIER, PurchaseStatus.REGISTERED, PaymentCondition.CASH), KEY), TOKEN);

        assertSame(existing, result);
        verifyNoInteractions(products);
        verify(service, never()).create(any(), any(), any());
    }

    @Test
    void concurrentDuplicateReturnsTheWinner() {
        var winner = stored(PurchaseType.EXPENSE, PurchaseStatus.REGISTERED);
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty()).thenReturn(Optional.of(winner));
        when(service.create(any(), any(), any())).thenThrow(new DuplicateIdempotencyKeyException(null));

        assertSame(winner, facade.create(new CreatePurchaseCommand(
            expense(10, SUPPLIER, PurchaseStatus.REGISTERED), KEY), TOKEN));
    }

    @Test
    void accountantListsOnlyExpenses() {
        grant("EXPENSES_READ");

        facade.list(query(null), TOKEN, purchase -> purchase);

        verify(service).list(argThat(query -> query.visibleTypes().equals(EnumSet.of(PurchaseType.EXPENSE))), any());
    }

    @Test
    void filteringByAnUnreadableTypeOrHavingNoReadPermissionIsDenied() {
        grant("EXPENSES_READ");
        var exception = assertThrows(ServiceException.class,
            () -> facade.list(query(PurchaseType.ASSET), TOKEN, purchase -> purchase));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());

        grant();
        exception = assertThrows(ServiceException.class, () -> facade.list(query(null), TOKEN, purchase -> purchase));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
        verify(service, never()).list(any(), any());
    }

    @Test
    void detailRequiresTheReadPermissionOfItsType() {
        grant("PURCHASES_READ");
        var expense = stored(PurchaseType.EXPENSE, PurchaseStatus.REGISTERED);
        when(service.get(10, ID)).thenReturn(expense);

        var exception = assertThrows(ServiceException.class, () -> facade.get(10, ID, TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());
    }

    @Test
    void changingTheTypeOfADraftRequiresBothUpdatePermissions() {
        grant("PURCHASES_UPDATE");
        var draft = stored(PurchaseType.PURCHASE, PurchaseStatus.DRAFT);
        when(service.get(10, ID)).thenReturn(draft);
        var toExpense = new UpdatePurchaseCommand(ID, 0, expense(10, SUPPLIER, PurchaseStatus.DRAFT));

        var exception = assertThrows(ServiceException.class, () -> facade.update(toExpense, TOKEN));
        assertEquals(ErrorCode.PERMISSION_DENIED, exception.getCode());

        grant("PURCHASES_UPDATE", "EXPENSES_UPDATE");
        facade.update(toExpense, TOKEN);
        verify(service).update(toExpense, Map.of(), ACTOR);
    }

    @Test
    void registeredRecordsAreImmutable() {
        grant("PURCHASES_UPDATE");
        var registered = stored(PurchaseType.ASSET, PurchaseStatus.REGISTERED);
        when(service.get(10, ID)).thenReturn(registered);

        var exception = assertThrows(ServiceException.class, () -> facade.update(
            new UpdatePurchaseCommand(ID, 0, asset(10, SUPPLIER, PurchaseStatus.REGISTERED)), TOKEN));
        assertEquals(ErrorCode.ALREADY_EXISTS, exception.getCode());
        verify(service, never()).update(any(), any(), any());
    }

    /** The purchase does not say the lots or the serial numbers: its receptions do. */
    @Test
    void aPurchaseWithLotsOrSerialsIsNotRecordedAsAlreadyReceived() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogProduct("Leche", true, true, true)));
        var exception = assertThrows(ServiceException.class,
            () -> facade.create(new CreatePurchaseCommand(purchase(10, SUPPLIER,
            PurchaseStatus.REGISTERED, PaymentCondition.CASH, ReceptionStatus.COMPLETE), KEY), TOKEN));
        assertEquals("receptionStatus: receptionNeedsLots", exception.getMessage());

        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogProduct("Laptop", true, true, false, true, null)));
        exception = assertThrows(ServiceException.class,
            () -> facade.create(new CreatePurchaseCommand(purchase(10, SUPPLIER,
            PurchaseStatus.REGISTERED, PaymentCondition.CASH, ReceptionStatus.COMPLETE), KEY), TOKEN));
        assertEquals("receptionStatus: receptionNeedsSerials", exception.getMessage());

        facade.create(new CreatePurchaseCommand(purchase(10, SUPPLIER, PurchaseStatus.REGISTERED, PaymentCondition.CASH,
            ReceptionStatus.PENDING), KEY), TOKEN);
        facade.create(new CreatePurchaseCommand(purchase(10, SUPPLIER, PurchaseStatus.DRAFT, PaymentCondition.CASH,
            ReceptionStatus.COMPLETE), KEY), TOKEN);
        verify(service, org.mockito.Mockito.times(2)).create(any(), any(), any());
    }

    @Test
    void aRegisteredPurchaseStoresItsWarehouseAndADraftOnlyIfItSaysIt() {
        when(service.findByIdempotencyKey(10, KEY)).thenReturn(Optional.empty());
        when(products.find(10, PRODUCT, TOKEN)).thenReturn(Optional.of(new CatalogProduct("Papel", true, true)));
        when(products.requireWarehouse(10, null, TOKEN)).thenReturn(WAREHOUSE);
        var draft = purchase(10, SUPPLIER, PurchaseStatus.DRAFT, PaymentCondition.CASH);
        var registered = purchase(10, SUPPLIER, PurchaseStatus.REGISTERED, PaymentCondition.CASH);

        facade.create(new CreatePurchaseCommand(draft, KEY), TOKEN);
        verify(products, never()).requireWarehouse(anyLong(), any(), any());
        facade.create(new CreatePurchaseCommand(registered, KEY), TOKEN);
        verify(service).create(eq(new CreatePurchaseCommand(registered.withWarehouse(WAREHOUSE), KEY)), any(), any());

        when(products.requireWarehouse(10, ID, TOKEN))
            .thenThrow(new ServiceException(ErrorCode.INVALID_ARGUMENT, "warehouseId: x"));
        assertThrows(ServiceException.class,
            () -> facade.create(new CreatePurchaseCommand(draft.withWarehouse(ID), KEY), TOKEN));
    }
}
