package com.sanigest.catalog.inventory.service;

import static com.sanigest.catalog.support.ProductCommands.dec;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.dtos.CurrentUserIdentity;
import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.StockReservation;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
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
    private final InventoryFacade facade = new InventoryFacade(users, permissions, movements, reservations, adjustments,
        mock(WarehouseService.class), mock(StockLevelService.class));

    @BeforeEach
    void actor() {
        when(users.resolve(TOKEN)).thenReturn(new CurrentUserIdentity(ACTOR));
    }

    @Test
    void movementsRequireInventoryRead() {
        var query = new StockMovementQuery(10, ID, 0, 20);
        facade.movements(query, TOKEN);
        verify(permissions).requirePermission(10, "INVENTORY_READ", TOKEN);
        verify(movements).history(query);

        doThrow(new ServiceException(ErrorCode.PERMISSION_DENIED, "No"))
            .when(permissions).requirePermission(10, "INVENTORY_READ", TOKEN);
        assertThrows(ServiceException.class, () -> facade.movements(query, TOKEN));
        verifyNoMoreInteractions(movements);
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
    void anAdjustmentNeedsAnExplanationAndADifferenceUnlessItIsACount() {
        assertEquals("lines[0].countedStock: Es igual a las existencias actuales; notes: Explica el motivo del ajuste",
            rejected(adjustment(StockAdjustmentReason.CORRECTION, null, "3", "3.0")));
        assertEquals("lines[0].countedStock: Con este motivo debe ser menor que las existencias actuales",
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
            .when(permissions).requirePermissionToSell(10, "INVOICES_CREATE", TOKEN);
        var reservation = new StockReservation(10, null, ID,
            Map.of(ID, BigDecimal.ONE));

        assertThrows(ServiceException.class, () -> facade.reserve(reservation, TOKEN));
        assertThrows(ServiceException.class, () -> facade.release(10, ID, TOKEN));
        verifyNoInteractions(reservations);
    }
}
