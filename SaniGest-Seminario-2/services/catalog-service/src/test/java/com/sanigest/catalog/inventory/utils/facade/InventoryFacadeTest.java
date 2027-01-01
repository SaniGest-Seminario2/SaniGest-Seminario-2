package com.sanigest.catalog.inventory.utils.facade;

import static com.sanigest.catalog.support.ProductCommands.dec;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.authorization.dtos.CurrentUserIdentity;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.service.KardexService;
import com.sanigest.catalog.inventory.service.StockAdjustmentService;
import com.sanigest.catalog.inventory.service.StockLevelService;
import com.sanigest.catalog.inventory.service.StockMovementService;
import com.sanigest.catalog.inventory.service.StockReservationService;
import com.sanigest.catalog.inventory.service.StockRevaluationService;
import com.sanigest.catalog.inventory.service.WarehouseService;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class InventoryFacadeTest {

    private static final String TOKEN = "Bearer t";
    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID ID = UUID.fromString("7d0c1c46-2a53-4f0e-8a39-6a2b7d1f9e10");

    private final CurrentUserResolver users = mock(CurrentUserResolver.class);
    private final CompanyPermissionClient permissions = mock(CompanyPermissionClient.class);
    private final StockMovementService movements = mock(StockMovementService.class);
    private final StockReservationService reservations = mock(StockReservationService.class);
    private final StockAdjustmentService adjustments = mock(StockAdjustmentService.class);
    private final WarehouseService warehouses = mock(WarehouseService.class);
    private final StockLevelService levels = mock(StockLevelService.class);
    private final KardexService kardex = mock(KardexService.class);
    private final StockRevaluationService revaluations = mock(StockRevaluationService.class);
    private final InventoryFacade facade = new InventoryFacade(users, permissions, movements, reservations, adjustments,
        warehouses, levels, kardex, revaluations);

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR, "Ana"));
    }

    @Test
    void theAuditLogKnowsWhoChangedAWarehouseOrItsLimits() {
        var values = new SaveWarehouseCommand(10, "ALM-02", "Sucursal", null, true, false);
        var settings = new StockSettings(10, ID, BigDecimal.ONE, null, null);
        facade.createWarehouse(values, TOKEN);
        facade.updateWarehouse(ID, values, 1, TOKEN);
        facade.updateLevel(settings, ID, 2, TOKEN);

        verify(permissions, times(3)).requirePermission(10, "INVENTORY_MANAGE", TOKEN);
        verify(warehouses).create(values, ACTOR);
        verify(warehouses).update(ID, values, 1, ACTOR);
        verify(levels).update(settings, ID, 2, ACTOR);
    }

    @Test
    void movementsRequireInventoryRead() {
        var query = new StockMovementQuery(10, ID, 0, 20);
        facade.listMovements(query, TOKEN);
        verify(permissions).requirePermission(10, "INVENTORY_READ", TOKEN);
        verify(movements).listHistory(query);

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "INVENTORY_READ", TOKEN);
        assertThrows(ServiceException.class, () -> facade.listMovements(query, TOKEN));
        verifyNoMoreInteractions(movements);
    }

    /** Purchases ask for them on behalf of who receives the goods, who may not see the inventory. */
    @Test
    void theStockedSerialsOnlyRequireReadingProducts() {
        facade.stockedSerials(10, ID, List.of("S1"), TOKEN);
        verify(permissions).requirePermission(10, "PRODUCTS_READ", TOKEN);
        verifyNoMoreInteractions(permissions);
    }

    @Test
    void adjustingStockRequiresInventoryManageAndKeepsWhoDidIt() {
        var command = adjustment(StockAdjustmentReason.LOSS, "Robo", "3", "1");
        facade.adjust(command, TOKEN);
        verify(permissions).requirePermission(10, "INVENTORY_MANAGE", TOKEN);
        verify(adjustments).adjust(command, ACTOR);

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "INVENTORY_MANAGE", TOKEN);
        assertThrows(ServiceException.class, () -> facade.adjust(command, TOKEN));
        verifyNoMoreInteractions(adjustments);
    }

    @Test
    void theKardexComesWithoutCostsForWhoCannotSeeThem() {
        var query = new KardexQuery(10, ID, null, null, null, null, 0, 20);
        var balance = new Kardex.Balance(dec("3"), dec("30.00"));
        var full = new Kardex(new PageResult<>(List.of(new Kardex.Entry(1, LocalDate.of(2026, 3, 1), StockMovementKind.SALE,
            StockEntry.Document.NONE, ID, "ALM-01", dec("-1"), null, dec("10"), dec("-10.00"), dec("1.00"), balance, null)),
            0, 20, 1, 1), balance, balance, true);
        when(kardex.getPage(query)).thenReturn(full);
        when(kardex.getAllEntries(query)).thenReturn(full);

        grant("INVENTORY_READ", "PRODUCTS_COST_READ");
        assertSame(full, facade.getKardex(query, TOKEN));
        assertThrows(ServiceException.class, () -> facade.exportKardex(query, TOKEN));

        grant("INVENTORY_READ", "REPORTS_EXPORT");
        for (var hidden : List.of(facade.getKardex(query, TOKEN), facade.exportKardex(query, TOKEN))) {
            var entry = hidden.page().items().getFirst();
            assertFalse(hidden.costs());
            assertEquals(dec("-1"), entry.quantity());
            assertEquals(dec("3"), hidden.closing().quantity());
            for (var cost : new BigDecimal[] {entry.unitCost(), entry.value(), entry.costDifference(), entry.balance().value(),
                    hidden.opening().value(), hidden.closing().value()}) {
                assertNull(cost);
            }
        }

        grant("PRODUCTS_COST_READ", "REPORTS_EXPORT");
        assertThrows(ServiceException.class, () -> facade.getKardex(query, TOKEN));
        assertThrows(ServiceException.class, () -> facade.exportKardex(query, TOKEN));
    }

    @Test
    void revaluingRequiresManagingTheInventoryAndSeeingTheCosts() {
        var command = new RevalueStockCommand(10, ID, ID, dec("5.00"), "Error");
        for (String only : List.of("INVENTORY_MANAGE", "PRODUCTS_COST_READ")) {
            grant(only);
            assertThrows(ServiceException.class, () -> facade.revalue(command, TOKEN));
        }
        verifyNoInteractions(revaluations);
        grant("INVENTORY_MANAGE", "PRODUCTS_COST_READ");
        facade.revalue(command, TOKEN);
        verify(revaluations).revalue(command, ACTOR);
    }

    private void grant(String... granted) {
        when(permissions.grantedPermissions(eq(10L), any(), eq(TOKEN))).thenReturn(Set.of(granted));
    }

    @Test
    void anAdjustmentNeedsAnExplanationAndADifferenceUnlessItIsACount() {
        assertEquals("lines[0].countedStock: adjustmentNoChange; notes: adjustmentNotes",
            rejected(adjustment(StockAdjustmentReason.CORRECTION, null, "3", "3.0")));
        assertEquals("lines[0].countedStock: adjustmentOnlyDecreases",
            rejected(adjustment(StockAdjustmentReason.DAMAGE, "Humedad", "3", "4")));
        verifyNoInteractions(adjustments);

        facade.adjust(adjustment(StockAdjustmentReason.COUNT, null, "3", "3"), TOKEN);
        verify(adjustments).adjust(any(), eq(ACTOR));
    }

    private String rejected(AdjustStockCommand command) {
        return assertThrows(ServiceException.class, () -> facade.adjust(command, TOKEN)).getMessage();
    }

    private static AdjustStockCommand adjustment(StockAdjustmentReason reason, String notes, String expected, String counted) {
        return new AdjustStockCommand(10, null, ID, reason, notes,
            List.of(new AdjustStockCommand.Line(ID, dec(expected), dec(counted))));
    }

    @Test
    void reservingStockRequiresPermissionToInvoice() {
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requirePermission(10, "INVOICES_CREATE", TOKEN);
        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "x"))
            .when(permissions).requireGrant(10, "INVOICES_CREATE", TOKEN);
        var reservation = new StockReservation(10, null, ID,
            Map.of(ID, BigDecimal.ONE));

        assertThrows(ServiceException.class, () -> facade.reserve(reservation, TOKEN));
        assertThrows(ServiceException.class, () -> facade.release(10, ID, TOKEN));
        verifyNoInteractions(reservations);
    }
}
