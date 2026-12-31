package com.sanigest.gateway.mappers;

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
import com.sanigest.gateway.dtos.KardexBalanceBody;
import com.sanigest.gateway.dtos.KardexEntryBody;
import com.sanigest.gateway.dtos.KardexPageBody;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.StockLevelBody;
import com.sanigest.gateway.dtos.StockLotBody;
import com.sanigest.gateway.dtos.StockRevaluationBody;
import com.sanigest.gateway.dtos.StockSerialBody;
import com.sanigest.gateway.dtos.WarehouseBody;

import java.util.List;

/** REST ↔ gRPC translation of warehouses, stock by warehouse and Kardex, with the names of {@link ProductRestMapper}. */
public final class InventoryRestMapper {

    private InventoryRestMapper() {}

    public static List<WarehouseBody> warehouses(ListWarehousesResponse r) {
        return r.getWarehousesList().stream().map(InventoryRestMapper::warehouse).toList();
    }

    public static WarehouseBody warehouse(Warehouse w) {
        return new WarehouseBody(w.getId(), w.getCompanyId(), w.getCode(), emptyToNull(w.getName()),
            emptyToNull(w.getAddress()), w.getActive(), w.getIsDefault(), w.getVersion());
    }

    public static PageBody<StockLevelBody> levels(ListStockLevelsResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getLevelsList().stream().map(InventoryRestMapper::level).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static StockLevelBody level(StockLevel l) {
        return new StockLevelBody(l.getProductId(), l.getProductName(), l.getSku(), ProductRestMapper.unit(l.getUnit()),
            ProductRestMapper.tracking(l.getTracking()), l.getWarehouseId(), l.getOnHand(), l.getReserved(), l.getExpired(), l.getAvailable(), emptyToNull(l.getMinStock()),
            emptyToNull(l.getMaxStock()), emptyToNull(l.getLocation()), ProductRestMapper.stockStatus(l.getStockStatus()),
            l.getVersion());
    }

    public static PageBody<StockLotBody> lots(ListStockLotsResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getLotsList().stream().map(InventoryRestMapper::lot).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static StockLotBody lot(StockLot l) {
        return new StockLotBody(l.getProductId(), l.getProductName(), l.getSku(), ProductRestMapper.unit(l.getUnit()),
            l.getWarehouseId(), emptyToNull(l.getLot()), emptyToNull(l.getExpiresOn()), l.getOnHand(), l.getReserved(), l.getAvailable(),
            l.getExpired());
    }

    public static PageBody<StockSerialBody> serials(ListStockSerialsResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getSerialsList().stream().map(InventoryRestMapper::serial).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static StockSerialBody serial(StockSerial s) {
        return new StockSerialBody(s.getProductId(), s.getProductName(), s.getSku(), s.getSerial(),
            ProductRestMapper.serialStatus(s.getStatus()), emptyToNull(s.getWarehouseId()), emptyToNull(s.getPurchaseId()),
            emptyToNull(s.getPurchaseNumber()), emptyToNull(s.getSaleId()), emptyToNull(s.getSaleNumber()),
            emptyToNull(s.getCustomerId()), emptyToNull(s.getWarrantyUntil()));
    }

    public static KardexPageBody kardex(GetKardexResponse r) {
        var page = r.getPage();
        return new KardexPageBody(r.getEntriesList().stream().map(InventoryRestMapper::entry).toList(), page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages(), balance(r.getOpening()), balance(r.getClosing()));
    }

    private static KardexEntryBody entry(KardexEntry e) {
        return new KardexEntryBody(e.getId(), e.getDate(), ProductRestMapper.movementKind(e.getKind()),
            emptyToNull(e.getDocumentId()), emptyToNull(e.getDocumentNumber()), emptyToNull(e.getPartId()),
            emptyToNull(e.getPartNumber()), e.getWarehouseId(), e.getQuantity(), emptyToNull(e.getMissing()),
            emptyToNull(e.getUnitCost()), emptyToNull(e.getValue()), emptyToNull(e.getCostDifference()), balance(e.getBalance()),
            emptyToNull(e.getNotes()));
    }

    private static KardexBalanceBody balance(KardexBalance b) {
        return new KardexBalanceBody(b.getQuantity(), emptyToNull(b.getValue()));
    }

    public static StockRevaluationBody revaluation(StockRevaluationResponse r) {
        return new StockRevaluationBody(r.getId(), r.getNumber(), r.getProductId(), r.getPreviousUnitCost(), r.getUnitCost(),
            r.getPreviousValue(), r.getValue(), ProductRestMapper.instant(r.getCreatedAt()));
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
