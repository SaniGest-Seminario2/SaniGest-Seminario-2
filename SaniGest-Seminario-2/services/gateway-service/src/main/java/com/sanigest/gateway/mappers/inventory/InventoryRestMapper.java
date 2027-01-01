package com.sanigest.gateway.mappers.inventory;

import com.sanigest.contract.catalog.v1.GetKardexResponse;
import com.sanigest.contract.catalog.v1.KardexBalance;
import com.sanigest.contract.catalog.v1.KardexEntry;
import com.sanigest.contract.catalog.v1.ListStockLevelsResponse;
import com.sanigest.contract.catalog.v1.ListStockLotsResponse;
import com.sanigest.contract.catalog.v1.ListStockSerialsResponse;
import com.sanigest.contract.catalog.v1.ListWarehousesResponse;
import com.sanigest.contract.catalog.v1.StockLevel;
import com.sanigest.contract.catalog.v1.StockLot;
import com.sanigest.contract.catalog.v1.StockRevaluationResponse;
import com.sanigest.contract.catalog.v1.StockSerial;
import com.sanigest.contract.catalog.v1.Warehouse;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.KardexBalanceBody;
import com.sanigest.gateway.dtos.inventory.KardexEntryBody;
import com.sanigest.gateway.dtos.inventory.KardexPageBody;
import com.sanigest.gateway.dtos.inventory.StockLevelBody;
import com.sanigest.gateway.dtos.inventory.StockLotBody;
import com.sanigest.gateway.dtos.inventory.StockRevaluationBody;
import com.sanigest.gateway.dtos.inventory.StockSerialBody;
import com.sanigest.gateway.dtos.inventory.WarehouseBody;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;

import java.util.List;

/** REST ↔ gRPC translation of warehouses, stock by warehouse and Kardex, with the names of {@link ProductRestMapper}. */
public final class InventoryRestMapper {

    private InventoryRestMapper() {}

    public static List<WarehouseBody> toWarehouses(ListWarehousesResponse response) {
        return response.getWarehousesList().stream().map(InventoryRestMapper::toWarehouse).toList();
    }

    public static WarehouseBody toWarehouse(Warehouse warehouse) {
        return new WarehouseBody(warehouse.getId(), warehouse.getCompanyId(), warehouse.getCode(),
            emptyToNull(warehouse.getName()),
            emptyToNull(warehouse.getAddress()), warehouse.getActive(), warehouse.getIsDefault(),
            warehouse.getVersion());
    }

    public static PageBody<StockLevelBody> toLevels(ListStockLevelsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getLevelsList().stream().map(InventoryRestMapper::toLevel).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static StockLevelBody toLevel(StockLevel stockLevel) {
        return new StockLevelBody(stockLevel.getProductId(), stockLevel.getProductName(), stockLevel.getSku(),
            ProductRestMapper.toUnit(stockLevel.getUnit()),
            ProductRestMapper.toTracking(stockLevel.getTracking()), stockLevel.getWarehouseId(), stockLevel.getOnHand(),
            stockLevel.getReserved(), stockLevel.getExpired(), stockLevel.getAvailable(),
            emptyToNull(stockLevel.getMinStock()),
            emptyToNull(stockLevel.getMaxStock()), emptyToNull(stockLevel.getLocation()),
            ProductRestMapper.stockStatus(stockLevel.getStockStatus()),
            stockLevel.getVersion());
    }

    public static PageBody<StockLotBody> toLots(ListStockLotsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getLotsList().stream().map(InventoryRestMapper::toLot).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static StockLotBody toLot(StockLot stockLot) {
        return new StockLotBody(stockLot.getProductId(), stockLot.getProductName(), stockLot.getSku(),
            ProductRestMapper.toUnit(stockLot.getUnit()),
            stockLot.getWarehouseId(), emptyToNull(stockLot.getLot()), emptyToNull(stockLot.getExpiresOn()),
            stockLot.getOnHand(), stockLot.getReserved(), stockLot.getAvailable(),
            stockLot.getExpired());
    }

    public static PageBody<StockSerialBody> toSerials(ListStockSerialsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getSerialsList().stream().map(InventoryRestMapper::toSerial).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static StockSerialBody toSerial(StockSerial stockSerial) {
        return new StockSerialBody(stockSerial.getProductId(), stockSerial.getProductName(), stockSerial.getSku(),
            stockSerial.getSerial(),
            ProductRestMapper.serialStatus(stockSerial.getStatus()), emptyToNull(stockSerial.getWarehouseId()),
            emptyToNull(stockSerial.getPurchaseId()),
            emptyToNull(stockSerial.getPurchaseNumber()), emptyToNull(stockSerial.getSaleId()),
            emptyToNull(stockSerial.getSaleNumber()),
            emptyToNull(stockSerial.getCustomerId()), emptyToNull(stockSerial.getWarrantyUntil()));
    }

    public static KardexPageBody toKardex(GetKardexResponse response) {
        var page = response.getPage();
        return new KardexPageBody(response.getEntriesList().stream().map(InventoryRestMapper::toEntry).toList(),
            page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages(), toBalance(response.getOpening()),
            toBalance(response.getClosing()));
    }

    private static KardexEntryBody toEntry(KardexEntry kardexEntry) {
        return new KardexEntryBody(kardexEntry.getId(), kardexEntry.getDate(),
            ProductRestMapper.movementKind(kardexEntry.getKind()),
            emptyToNull(kardexEntry.getDocumentId()), emptyToNull(kardexEntry.getDocumentNumber()),
            emptyToNull(kardexEntry.getPartId()),
            emptyToNull(kardexEntry.getPartNumber()), kardexEntry.getWarehouseId(), kardexEntry.getQuantity(),
            emptyToNull(kardexEntry.getMissing()),
            emptyToNull(kardexEntry.getUnitCost()), emptyToNull(kardexEntry.getValue()),
            emptyToNull(kardexEntry.getCostDifference()), toBalance(kardexEntry.getBalance()),
            emptyToNull(kardexEntry.getNotes()));
    }

    private static KardexBalanceBody toBalance(KardexBalance kardexBalance) {
        return new KardexBalanceBody(kardexBalance.getQuantity(), emptyToNull(kardexBalance.getValue()));
    }

    public static StockRevaluationBody toRevaluation(StockRevaluationResponse response) {
        return new StockRevaluationBody(response.getId(), response.getNumber(), response.getProductId(),
            response.getPreviousUnitCost(), response.getUnitCost(),
            response.getPreviousValue(), response.getValue(), ProductRestMapper.toInstant(response.getCreatedAt()));
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
