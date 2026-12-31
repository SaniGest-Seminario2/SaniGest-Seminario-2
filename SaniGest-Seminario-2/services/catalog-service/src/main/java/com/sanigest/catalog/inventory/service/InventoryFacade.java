package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.client.CompanyPermissionClient;
import com.sanigest.catalog.client.CurrentUserResolver;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.enums.CatalogPermission;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.StockLevel;
import com.sanigest.catalog.inventory.dtos.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.StockMovement;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.StockReservation;
import com.sanigest.catalog.inventory.dtos.Warehouse;
import com.sanigest.catalog.inventory.policy.StockAdjustmentPolicy;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Identity (User Service) and authorization (Company Service) <b>outside</b> the transaction, as in {@code ProductFacade}. */
@Component
public class InventoryFacade {

    private final CurrentUserResolver currentUser;
    private final CompanyPermissionClient permissions;
    private final StockMovementService movements;
    private final StockReservationService reservations;
    private final StockAdjustmentService adjustments;
    private final WarehouseService warehouses;
    private final StockLevelService levels;

    public InventoryFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            StockMovementService movements, StockReservationService reservations, StockAdjustmentService adjustments,
            WarehouseService warehouses, StockLevelService levels) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.movements = movements;
        this.reservations = reservations;
        this.adjustments = adjustments;
        this.warehouses = warehouses;
        this.levels = levels;
    }

    /** Stock history: it only requires {@code INVENTORY_READ}. Without costs. */
    public PageResult<StockMovement> movements(StockMovementQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return movements.history(query);
    }

    /** Adjustment or physical count: it requires {@code INVENTORY_MANAGE} and stores who did it. */
    public StockAdjustment adjust(AdjustStockCommand command, String authorization) {
        StockAdjustmentPolicy.check(command);
        var actor = currentUser.resolve(authorization);
        require(command.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return adjustments.adjust(command, actor.userId());
    }

    /** @return what is available of each product that falls short; empty if it was reserved */
    public Map<UUID, BigDecimal> reserve(StockReservation reservation, String authorization) {
        boolean allowNegative = permissions.requirePermissionToSell(reservation.companyId(),
            CatalogPermission.INVOICES_CREATE.name(), authorization);
        return reservations.reserve(reservation, allowNegative);
    }

    public void release(long companyId, UUID reservationId, String authorization) {
        require(companyId, CatalogPermission.INVOICES_CREATE, authorization);
        reservations.release(companyId, reservationId);
    }

    public List<Warehouse> warehouses(long companyId, String authorization) {
        require(companyId, CatalogPermission.INVENTORY_READ, authorization);
        return warehouses.list(companyId);
    }

    /** @param warehouseId {@code null}: the default one */
    public Warehouse warehouse(long companyId, UUID warehouseId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return warehouses.get(companyId, warehouseId);
    }

    public Warehouse createWarehouse(SaveWarehouseCommand values, String authorization) {
        require(values.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return warehouses.create(values);
    }

    public Warehouse updateWarehouse(UUID id, SaveWarehouseCommand values, long expectedVersion, String authorization) {
        require(values.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return warehouses.update(id, values, expectedVersion);
    }

    public PageResult<StockLevel> levels(StockLevelQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return levels.page(query);
    }

    public StockLevel updateLevel(StockSettings settings, UUID warehouseId, long expectedVersion, String authorization) {
        require(settings.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return levels.update(settings, warehouseId, expectedVersion);
    }

    private void require(long companyId, CatalogPermission permission, String authorization) {
        permissions.requirePermission(companyId, permission.name(), authorization);
    }
}
