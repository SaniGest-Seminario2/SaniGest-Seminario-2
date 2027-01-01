package com.sanigest.catalog.inventory.service;

import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.query.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.query.StockLotQuery;
import com.sanigest.catalog.inventory.dtos.query.StockSerialQuery;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.dtos.view.StockLot;
import com.sanigest.catalog.inventory.dtos.view.StockSerial;
import com.sanigest.catalog.inventory.exceptions.StockLevelErrors;
import com.sanigest.catalog.inventory.exceptions.WarehouseErrors;
import com.sanigest.catalog.inventory.messaging.outbox.StockAuditOutbox;
import com.sanigest.catalog.inventory.repository.StockLevelRepository;
import com.sanigest.catalog.inventory.repository.StockLotRepository;
import com.sanigest.catalog.inventory.repository.StockSerialRepository;
import com.sanigest.catalog.inventory.repository.WarehouseRepository;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Stock by warehouse, by lot and by serial number: reading it, and its limits and location. */
@Service
public class StockLevelService {

    private final StockLevelRepository levels;
    private final StockLotRepository lots;
    private final StockSerialRepository serials;
    private final WarehouseRepository warehouses;
    private final StockAuditOutbox auditOutbox;

    public StockLevelService(StockLevelRepository levels, StockLotRepository lots, StockSerialRepository serials,
        WarehouseRepository warehouses, StockAuditOutbox auditOutbox) {
        this.levels = levels;
        this.lots = lots;
        this.serials = serials;
        this.warehouses = warehouses;
        this.auditOutbox = auditOutbox;
    }

    @Transactional(readOnly = true)
    public PageResult<StockLevel> listStockLevels(StockLevelQuery query) {
        checkWarehouse(query.companyId(), query.warehouseId());
        return levels.findPage(query, now());
    }

    @Transactional(readOnly = true)
    public PageResult<StockLot> listLots(StockLotQuery query) {
        checkWarehouse(query.companyId(), query.warehouseId());
        return lots.findPage(query, now());
    }

    @Transactional(readOnly = true)
    public PageResult<StockSerial> listSerials(StockSerialQuery query) {
        checkWarehouse(query.companyId(), query.warehouseId());
        return serials.findPage(query);
    }

    @Transactional(readOnly = true)
    public Map<String, Optional<UUID>> stockedSerials(long companyId, UUID productId, List<String> chosen) {
        return serials.findStocked(companyId, productId, chosen, now());
    }

    private void checkWarehouse(long companyId, UUID warehouseId) {
        if (warehouseId != null && !warehouses.exists(companyId, warehouseId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseErrors.FOREIGN);
        }
    }

    /**
     * With a single warehouse, its limits and location are also those of the product's record: they are the same data.
     *
     * @param expectedVersion 0 if the product has never been in that warehouse
     */
    @Transactional
    public StockLevel update(StockSettings settings, UUID warehouseId, long expectedVersion, UUID actorId) {
        long companyId = settings.companyId();
        if (!warehouses.exists(companyId, warehouseId)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, WarehouseErrors.FOREIGN);
        }
        if (levels.lock(companyId, settings.productId(), warehouseId).isEmpty()) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductErrors.NOT_FOUND);
        }
        if (levels.findVersion(settings.productId(), warehouseId) != expectedVersion) {
            throw new ServiceException(ErrorCode.ALREADY_EXISTS, StockLevelErrors.VERSION_CONFLICT);
        }
        // It is not there yet if the product has never been in that warehouse.
        var before = levels.find(companyId, settings.productId(), warehouseId, now());
        levels.save(settings, warehouseId);
        if (warehouses.list(companyId).size() == 1) {
            levels.copyToRecord(settings, now());
        }
        var after = levels.find(companyId, settings.productId(), warehouseId, now()).orElseThrow();
        auditOutbox.appendUpdated(before, after, companyId, actorId);
        return after;
    }

    private static OffsetDateTime now() {
        return OffsetDateTime.now(ZoneOffset.UTC);
    }
}
