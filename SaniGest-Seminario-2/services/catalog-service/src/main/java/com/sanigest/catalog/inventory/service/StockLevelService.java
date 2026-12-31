package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.StockLevel;
import com.sanigest.catalog.inventory.dtos.StockLevelQuery;
import com.sanigest.catalog.inventory.repository.StockLevels;
import com.sanigest.catalog.inventory.repository.Warehouses;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock by warehouse: reading it, and its limits and location. */
@Service
public class StockLevelService {

    static final String VERSION_CONFLICT = "Otro usuario modificó estos datos; recárgalos antes de guardar";

    private final StockLevels levels;
    private final Warehouses warehouses;

    public StockLevelService(StockLevels levels, Warehouses warehouses) {
        this.levels = levels;
        this.warehouses = warehouses;
    }

    @Transactional(readOnly = true)
    public PageResult<StockLevel> page(StockLevelQuery query) {
        if (query.warehouseId() != null && !warehouses.exists(query.companyId(), query.warehouseId())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseService.FOREIGN);
        }
        return levels.page(query, now());
    }

    /**
     * With a single warehouse, its limits and location are also those of the product's record: they are the same data.
     *
     * @param expectedVersion 0 if the product has never been in that warehouse
     */
    @Transactional
    public StockLevel update(StockSettings settings, UUID warehouseId, long expectedVersion) {
        long companyId = settings.companyId();
        if (!warehouses.exists(companyId, warehouseId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseService.FOREIGN);
        }
        if (levels.lock(companyId, settings.productId(), warehouseId).isEmpty()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductService.NOT_FOUND);
        }
        if (levels.version(settings.productId(), warehouseId) != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, VERSION_CONFLICT);
        }
        levels.save(settings, warehouseId);
        if (warehouses.list(companyId).size() == 1) {
            levels.copyToRecord(settings, now());
        }
        return levels.find(companyId, settings.productId(), warehouseId, now()).orElseThrow();
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
