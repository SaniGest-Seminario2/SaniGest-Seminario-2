package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.repository.StockHistory;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.Warehouses;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the inventory does when a product's record changes. */
@Service
public class ProductStockService implements Inventory {

    private final Warehouses warehouses;
    private final StockLevels levels;
    private final StockHistory history;

    public ProductStockService(Warehouses warehouses, StockLevels levels, StockHistory history) {
        this.warehouses = warehouses;
        this.levels = levels;
        this.history = history;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void productCreated(StockSettings settings, BigDecimal stock, Instant createdAt) {
        UUID warehouseId = warehouses.defaultOf(settings.companyId());
        levels.enter(settings, warehouseId, stock);
        if (stock.signum() > 0) {
            history.append(settings.companyId(), settings.productId(), warehouseId, StockMovementKind.INITIAL, stock, stock,
                null, null, createdAt);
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
    public BigDecimal openingStock(long companyId, UUID productId) {
        return history.openingStock(companyId, productId);
    }
}
