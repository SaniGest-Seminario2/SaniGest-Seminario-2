package com.sanigest.catalog.service;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.AdjustStockCommand;
import com.sanigest.catalog.dtos.CurrentUserIdentity;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.catalog.enums.StockAdjustmentReason;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

class ProductFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID SUPPLIER = UUID.fromString("2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b");
    private static final UUID ID = UUID.fromString("7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10");
    private static final ProductQuery QUERY = new ProductQuery(10, 0, 20, "", "", null, null, null, ProductSort.NAME_ASC);

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final SupplierClient suppliers = mock(SupplierClient.class);
    private final ProductService service = mock(ProductService.class);
    private final StockReservationService reservations = mock(StockReservationService.class);
    private final StockAdjustmentService adjustments = mock(StockAdjustmentService.class);
    private final ProductFacade facade = new ProductFacade(users, permissions, suppliers, service, reservations,
        adjustments);

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
        grant("PRODUCTS_READ", "PRODUCTS_COST_READ");
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), any(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void createAuthorizesThenChecksTheSupplierThenPersists() {
        var command = withSupplier(service(10, "Consultoría", null), SUPPLIER);
        when(suppliers.requireName(10, SUPPLIER, TOKEN)).thenReturn("Sol");
        when(service.create(command, ACTOR)).thenReturn(stored(SUPPLIER));

        assertEquals("Sol", facade.create(command, TOKEN).mainSupplierName());

        InOrder order = inOrder(users, permissions, suppliers, service);
        order.verify(users).resolve(TOKEN);
        order.verify(permissions).requirePermission(10, "PRODUCTS_CREATE", TOKEN);
        order.verify(suppliers).requireName(10, SUPPLIER, TOKEN);
        order.verify(service).create(command, ACTOR);
    }

    @Test
    void movementsRequireInventoryRead() {
        var query = new com.sanigest.catalog.dtos.StockMovementQuery(10, ID, 0, 20);
        facade.movements(query, TOKEN);
        verify(permissions).requirePermission(10, "INVENTORY_READ", TOKEN);
        verify(service).movements(query);

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "INVENTORY_READ", TOKEN);
        assertThrows(ServiceException.class, () -> facade.movements(query, TOKEN));
        verifyNoMoreInteractions(service);
    }

    @Test
    void adjustingStockRequiresInventoryManageAndKeepsWhoDidIt() {
        var command = adjustment(StockAdjustmentReason.LOSS, "Robo", "3", "1");
        facade.adjustStock(command, TOKEN);
        verify(permissions).requirePermission(10, "INVENTORY_MANAGE", TOKEN);
        verify(adjustments).adjust(command, ACTOR);

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "INVENTORY_MANAGE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.adjustStock(command, TOKEN));
        verifyNoMoreInteractions(adjustments);
    }

    @Test
    void anAdjustmentNeedsAnExplanationAndADifferenceUnlessItIsACount() {
        assertEquals("lines[0].countedStock: Es igual a las existencias actuales; notes: Explica el motivo del ajuste",
            rejected(adjustment(StockAdjustmentReason.CORRECTION, null, "3", "3.0")));
        assertEquals("lines[0].countedStock: Con este motivo debe ser menor que las existencias actuales",
            rejected(adjustment(StockAdjustmentReason.DAMAGE, "Humedad", "3", "4")));
        verifyNoInteractions(adjustments);

        facade.adjustStock(adjustment(StockAdjustmentReason.COUNT, null, "3", "3"), TOKEN);
        verify(adjustments).adjust(any(), eq(ACTOR));
    }

    private String rejected(AdjustStockCommand command) {
        return assertThrows(ServiceException.class, () -> facade.adjustStock(command, TOKEN)).getMessage();
    }

    private static AdjustStockCommand adjustment(StockAdjustmentReason reason, String notes, String expected, String counted) {
        return new AdjustStockCommand(10, ID, reason, notes,
            List.of(new AdjustStockCommand.Line(ID, dec(expected), dec(counted))));
    }

    @Test
    void importAppliesTheRulesOfTheCreationToEveryRow() {
        var rows = List.of(service(10, "A", null), tracked(10, "B", "B", "1", "1"));
        facade.importAll(10, rows, false, TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_CREATE", TOKEN);
        verify(service).importAll(10, rows, ACTOR, false);

        var invalid = List.of(rows.get(0), tracked(10, "C", null, "1", null));
        var e = assertThrows(ServiceException.class, () -> facade.importAll(10, invalid, false, TOKEN));
        assertEquals("rows[1].minStock: Es obligatorio", e.getMessage());
        var withSupplier = List.of(withSupplier(rows.get(0), SUPPLIER));
        assertThrows(ServiceException.class, () -> facade.importAll(10, withSupplier, false, TOKEN));
        verifyNoMoreInteractions(service);
        verifyNoInteractions(suppliers);
    }

    @Test
    void unknownSupplierNeverPersists() {
        when(suppliers.requireName(10, SUPPLIER, TOKEN))
            .thenThrow(new ServiceException(ErrorCode.INVALID_ARGUMENT, "mainSupplierId: x"));
        assertThrows(ServiceException.class,
            () -> facade.create(withSupplier(service(10, "X", null), SUPPLIER), TOKEN));
        verifyNoInteractions(service);
    }

    @Test
    void readsRequireProductsReadWithoutResolvingTheActor() {
        when(service.get(10, ID)).thenReturn(stored(null));
        facade.list(QUERY, TOKEN, (p, cost) -> p);
        facade.summary(10, TOKEN);
        facade.get(10, ID, TOKEN);
        verify(permissions, times(2)).grantedPermissions(10, Set.of("PRODUCTS_READ", "PRODUCTS_COST_READ"), TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_READ", TOKEN);
        verifyNoInteractions(users, suppliers);
    }

    @Test
    void costIsOnlyVisibleWithItsPermission() {
        when(service.get(10, ID)).thenReturn(stored(null));
        when(service.list(eq(QUERY), any())).thenAnswer(call -> {
            Function<Product, Object> mapper = call.getArgument(1);
            return new PageResult<>(List.of(mapper.apply(stored(null))), 0, 20, 1, 1);
        });
        assertTrue(facade.get(10, ID, TOKEN).costVisible());
        assertEquals(List.of(true), facade.list(QUERY, TOKEN, (p, cost) -> cost).items());

        grant("PRODUCTS_READ");
        assertFalse(facade.get(10, ID, TOKEN).costVisible());
        assertEquals(List.of(false), facade.list(QUERY, TOKEN, (p, cost) -> cost).items());
    }

    @Test
    void costPermissionAloneDoesNotGrantReading() {
        grant("PRODUCTS_COST_READ");
        assertThrows(ServiceException.class, () -> facade.get(10, ID, TOKEN));
        assertThrows(ServiceException.class, () -> facade.list(QUERY, TOKEN, (p, cost) -> p));
        verifyNoInteractions(service);
    }

    @Test
    void deniedActorNeverReachesTheDatabaseNorTheSupplier() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(eq(10L), any(), eq(TOKEN));
        grant();
        var command = withSupplier(service(10, "X", null), SUPPLIER);

        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertThrows(ServiceException.class, () -> facade.list(QUERY, TOKEN, (p, cost) -> p));
        assertThrows(ServiceException.class, () -> facade.summary(10, TOKEN));
        assertThrows(ServiceException.class, () -> facade.get(10, ID, TOKEN));
        assertThrows(ServiceException.class, () -> facade.update(new UpdateProductCommand(ID, 0, command), TOKEN));
        verifyNoInteractions(service, suppliers);
    }

    @Test
    void detailIsReturnedEvenWithoutTheSupplierName() {
        when(service.get(10, ID)).thenReturn(stored(SUPPLIER));
        when(suppliers.findName(10, SUPPLIER, TOKEN)).thenReturn(null);
        assertNull(facade.get(10, ID, TOKEN).mainSupplierName());
    }

    @Test
    void updateOnlyChecksTheSupplierWhenItChanges() {
        var command = new UpdateProductCommand(ID, 3, withSupplier(service(10, "X", "A"), SUPPLIER));
        when(service.update(command)).thenReturn(stored(SUPPLIER));

        when(service.get(10, ID)).thenReturn(stored(SUPPLIER));
        facade.update(command, TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_UPDATE", TOKEN);
        verify(suppliers, never()).requireName(anyLong(), any(), any());

        when(service.get(10, ID)).thenReturn(stored(null));
        when(suppliers.requireName(10, SUPPLIER, TOKEN)).thenReturn("Sol");
        assertEquals("Sol", facade.update(command, TOKEN).mainSupplierName());
        verifyNoInteractions(users);
    }

    @Test
    void invalidBusinessRulesFailBeforeAnyRemoteCall() {
        var invalid = tracked(10, "X", null, "1", "1");
        var command = new com.sanigest.catalog.dtos.CreateProductCommand(10,
            com.sanigest.catalog.enums.ProductType.SERVICE, "X", null, null, null, invalid.unit(), null, invalid.cost(),
            invalid.price(), invalid.taxRate(), invalid.taxExempt(), false, null, null, null, null, null, invalid.status(), true, true);
        assertThrows(ServiceException.class, () -> facade.create(command, TOKEN));
        assertThrows(ServiceException.class, () -> facade.update(new UpdateProductCommand(ID, 0, command), TOKEN));
        verifyNoInteractions(users, permissions, suppliers, service);
    }

    private static Product stored(UUID supplierId) {
        return Product.create(withSupplier(service(10, "X", "A"), supplierId), "A", ACTOR);
    }

    @Test
    void reservingStockRequiresPermissionToInvoice() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requirePermission(10, "INVOICES_CREATE", TOKEN);
        var reservation = new com.sanigest.catalog.dtos.StockReservation(10, ID,
            java.util.Map.of(ID, java.math.BigDecimal.ONE));

        assertThrows(ServiceException.class, () -> facade.reserveStock(reservation, TOKEN));
        assertThrows(ServiceException.class, () -> facade.releaseStock(10, ID, TOKEN));
        verifyNoInteractions(reservations);
    }
}
