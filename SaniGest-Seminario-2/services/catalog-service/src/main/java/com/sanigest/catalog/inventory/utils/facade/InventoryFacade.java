package com.sanigest.catalog.inventory.utils.facade;

import com.sanigest.authorization.client.CompanyPermissionClient;
import com.sanigest.authorization.client.CurrentUserResolver;
import com.sanigest.catalog.enums.permission.CatalogPermission;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.query.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.query.StockLotQuery;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.query.StockSerialQuery;
import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.dtos.view.StockLot;
import com.sanigest.catalog.inventory.dtos.view.StockMovement;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.dtos.view.StockRevaluation;
import com.sanigest.catalog.inventory.dtos.view.StockSerial;
import com.sanigest.catalog.inventory.dtos.view.StockShortage;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.catalog.inventory.policy.StockAdjustmentPolicy;
import com.sanigest.catalog.inventory.service.KardexService;
import com.sanigest.catalog.inventory.service.StockAdjustmentService;
import com.sanigest.catalog.inventory.service.StockLevelService;
import com.sanigest.catalog.inventory.service.StockMovementService;
import com.sanigest.catalog.inventory.service.StockReservationService;
import com.sanigest.catalog.inventory.service.StockRevaluationService;
import com.sanigest.catalog.inventory.service.WarehouseService;
import com.sanigest.paging.PageResult;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;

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
    private final KardexService kardex;
    private final StockRevaluationService revaluations;

    public InventoryFacade(CurrentUserResolver currentUser, CompanyPermissionClient permissions,
            StockMovementService movements, StockReservationService reservations, StockAdjustmentService adjustments,
            WarehouseService warehouses, StockLevelService levels, KardexService kardex,
            StockRevaluationService revaluations) {
        this.currentUser = currentUser;
        this.permissions = permissions;
        this.movements = movements;
        this.reservations = reservations;
        this.adjustments = adjustments;
        this.warehouses = warehouses;
        this.levels = levels;
        this.kardex = kardex;
        this.revaluations = revaluations;
    }

    /** Stock history: it only requires {@code INVENTORY_READ}. Without costs. */
    public PageResult<StockMovement> listMovements(StockMovementQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return movements.listHistory(query);
    }

    /** Valued history: it requires {@code INVENTORY_READ}, and comes without costs if they cannot see them. */
    public Kardex getKardex(KardexQuery query, String authorization) {
        boolean costs = grantsCosts(query.companyId(), authorization, CatalogPermission.INVENTORY_READ);
        var result = kardex.getPage(query);
        return costs ? result : result.withoutCosts();
    }

    /** The whole filter: it also requires {@code REPORTS_EXPORT}. */
    public Kardex exportKardex(KardexQuery query, String authorization) {
        boolean costs = grantsCosts(query.companyId(), authorization, CatalogPermission.INVENTORY_READ,
            CatalogPermission.REPORTS_EXPORT);
        var result = kardex.getAllEntries(query);
        return costs ? result : result.withoutCosts();
    }

    /** It requires {@code INVENTORY_MANAGE} and {@code PRODUCTS_COST_READ}, and stores who did it. */
    public StockRevaluation revalue(RevalueStockCommand command, String authorization) {
        var actor = currentUser.resolve(authorization);
        grantsCosts(command.companyId(), authorization, CatalogPermission.INVENTORY_MANAGE, CatalogPermission.PRODUCTS_COST_READ);
        return revaluations.revalue(command, actor.userId());
    }

    /** Adjustment or physical count: it requires {@code INVENTORY_MANAGE} and stores who did it. */
    public StockAdjustment adjust(AdjustStockCommand command, String authorization) {
        StockAdjustmentPolicy.check(command);
        var actor = currentUser.resolve(authorization);
        require(command.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return adjustments.adjust(command, actor.userId());
    }

    /** @return the lots chosen and the products that fall short; empty if it was reserved */
    public List<StockShortage> reserve(StockReservation reservation, String authorization) {
        boolean allowNegative = permissions.requireGrant(reservation.companyId(),
            CatalogPermission.INVOICES_CREATE.name(), authorization).allowNegativeStock();
        return reservations.reserve(reservation, allowNegative);
    }

    public void release(long companyId, UUID reservationId, String authorization) {
        require(companyId, CatalogPermission.INVOICES_CREATE, authorization);
        reservations.release(companyId, reservationId);
    }

    public List<Warehouse> listWarehouses(long companyId, String authorization) {
        require(companyId, CatalogPermission.INVENTORY_READ, authorization);
        return warehouses.list(companyId);
    }

    /** @param warehouseId {@code null}: the default one */
    public Warehouse getWarehouse(long companyId, UUID warehouseId, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return warehouses.get(companyId, warehouseId);
    }

    public Warehouse createWarehouse(SaveWarehouseCommand values, String authorization) {
        var actor = currentUser.resolve(authorization);
        require(values.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return warehouses.create(values, actor.userId());
    }

    public Warehouse updateWarehouse(UUID id, SaveWarehouseCommand values, long expectedVersion, String authorization) {
        var actor = currentUser.resolve(authorization);
        require(values.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return warehouses.update(id, values, expectedVersion, actor.userId());
    }

    public PageResult<StockLevel> listStockLevels(StockLevelQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return levels.listStockLevels(query);
    }

    public PageResult<StockLot> listLots(StockLotQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return levels.listLots(query);
    }

    public PageResult<StockSerial> listSerials(StockSerialQuery query, String authorization) {
        require(query.companyId(), CatalogPermission.INVENTORY_READ, authorization);
        return levels.listSerials(query);
    }

    /** Only {@code PRODUCTS_READ}, like {@link #warehouse}: whoever receives or returns does not need to see the inventory. */
    public Map<String, Optional<UUID>> stockedSerials(long companyId, UUID productId, List<String> serials, String authorization) {
        require(companyId, CatalogPermission.PRODUCTS_READ, authorization);
        return levels.stockedSerials(companyId, productId, serials);
    }

    public StockLevel updateLevel(StockSettings settings, UUID warehouseId, long expectedVersion, String authorization) {
        var actor = currentUser.resolve(authorization);
        require(settings.companyId(), CatalogPermission.INVENTORY_MANAGE, authorization);
        return levels.update(settings, warehouseId, expectedVersion, actor.userId());
    }

    /** Requires {@code required}, in a single call, and says whether they can also see the costs. */
    private boolean grantsCosts(long companyId, String authorization, CatalogPermission... required) {
        String cost = CatalogPermission.PRODUCTS_COST_READ.name();
        var names = Stream.of(required).map(CatalogPermission::name).toList();
        var granted = permissions.grantedPermissions(companyId, Stream.concat(names.stream(), Stream.of(cost)).distinct().toList(),
            authorization);
        names.forEach(name -> CompanyPermissionClient.require(granted, name));
        return granted.contains(cost);
    }

    private void require(long companyId, CatalogPermission permission, String authorization) {
        permissions.requirePermission(companyId, permission.name(), authorization);
    }
}
