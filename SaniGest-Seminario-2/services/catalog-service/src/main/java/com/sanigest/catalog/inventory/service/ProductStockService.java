package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.inventory.Inventory;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.enums.StockMovementKind;
import com.sanigest.catalog.inventory.repository.DefaultWarehouse;
import com.sanigest.catalog.inventory.repository.StockHistory;
import com.sanigest.catalog.inventory.repository.StockLevels;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** What the inventory does when a product's record changes. */
@Service
public class ProductStockService implements Inventory {

    private final DefaultWarehouse defaultWarehouse;
    private final StockLevels levels;
    private final StockHistory history;

    public ProductStockService(DefaultWarehouse defaultWarehouse, StockLevels levels, StockHistory history) {
        this.defaultWarehouse = defaultWarehouse;
        this.levels = levels;
        this.history = history;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void productCreated(StockSettings settings, BigDecimal stock, Instant createdAt) {
        UUID warehouseId = defaultWarehouse.of(settings.companyId());
        levels.save(settings, warehouseId, stock);
        if (stock.signum() > 0) {
            history.append(settings.companyId(), settings.productId(), warehouseId, StockMovementKind.INITIAL, stock, stock,
                null, null, createdAt);
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void settingsChanged(StockSettings settings) {
        levels.save(settings, defaultWarehouse.of(settings.companyId()), BigDecimal.ZERO);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void trackingStopped(long companyId, UUID productId) {
        levels.delete(companyId, productId);
    }

    @Override
    public BigDecimal openingStock(long companyId, UUID productId) {
        return history.openingStock(companyId, productId);
    }
}
