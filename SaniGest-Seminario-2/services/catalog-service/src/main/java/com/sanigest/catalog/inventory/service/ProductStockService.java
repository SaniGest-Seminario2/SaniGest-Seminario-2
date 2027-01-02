package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.view.StockEntry;
import com.sanigest.catalog.inventory.enums.type.StockMovementKind;
import com.sanigest.catalog.inventory.messaging.outbox.StockValueOutbox;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.catalog.inventory.repository.StockMovementRepository;
import com.sanigest.catalog.inventory.repository.WarehouseRepository;
import com.sanigest.catalog.inventory.utils.calculator.InventoryValue;
import com.sanigest.catalog.inventory.utils.time.BusinessDay;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the inventory does when a product's record changes. */
@Service
public class ProductStockService implements Inventory {

    private final WarehouseService warehouseService;
    private final WarehouseRepository warehouses;
    private final StockLevelRepository levels;
    private final StockMovementRepository history;
    private final StockValueOutbox valued;

    public ProductStockService(WarehouseService warehouseService, WarehouseRepository warehouses,
        StockLevelRepository levels, StockMovementRepository history,
            StockValueOutbox valued) {
        this.warehouseService = warehouseService;
        this.warehouses = warehouses;
        this.levels = levels;
        this.history = history;
        this.valued = valued;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void productCreated(StockSettings settings, UUID chosenId, BigDecimal stock, Instant createdAt) {
        UUID warehouseId = warehouseService.resolve(settings.companyId(), chosenId);
        levels.enter(settings, warehouseId, stock);
        if (stock.signum() > 0) {
            // The record is already saved with these units and their value: only the history is missing.
            var value = levels.findInventoryValue(settings.productId());
            valued.appendValuation(List.of(history.append(new StockEntry(settings.companyId(), settings.productId(),
                warehouseId, StockMovementKind.INITIAL,
                stock, null, null, StockEntry.Document.NONE, BusinessDay.of(createdAt), createdAt),
                new InventoryValue.Change(value, value.value(), value.average(), BigDecimal.ZERO))));
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settingsChanged(StockSettings settings) {
        UUID warehouseId = warehouses.defaultOf(settings.companyId());
        levels.enter(settings, warehouseId, BigDecimal.ZERO);
        if (warehouses.list(settings.companyId()).size() == 1) {
            levels.save(settings, warehouseId);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void trackingStopped(long companyId, UUID productId) {
        if (levels.hasUnits(productId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "trackInventory: " + ProductPolicy.HAS_STOCK);
        }
        levels.delete(companyId, productId);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void trackingChanged(UUID productId) {
        if (levels.hasUnits(productId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "tracking: " + ProductPolicy.TRACKING_HAS_STOCK);
        }
    }

    @Override
    public boolean hasHistory(long companyId, UUID productId) {
        return history.mentions(companyId, productId);
    }

    @Override
    public BigDecimal openingStock(long companyId, UUID productId) {
        return history.openingStock(companyId, productId);
    }
}
