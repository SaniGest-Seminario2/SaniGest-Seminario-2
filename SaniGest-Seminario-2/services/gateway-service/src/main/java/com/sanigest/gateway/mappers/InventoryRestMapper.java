package com.sanigest.gateway.mappers;

import com.sanigest.contract.catalog.v1.ListStockLevelsResponse;
import com.sanigest.contract.catalog.v1.ListWarehousesResponse;
import com.sanigest.contract.catalog.v1.StockLevel;
import com.sanigest.contract.catalog.v1.Warehouse;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.StockLevelBody;
import com.sanigest.gateway.dtos.WarehouseBody;

import java.util.List;

/** REST ↔ gRPC translation of warehouses and stock by warehouse, with the names of {@link ProductRestMapper}. */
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
            l.getWarehouseId(), l.getOnHand(), l.getReserved(), l.getAvailable(), emptyToNull(l.getMinStock()),
            emptyToNull(l.getMaxStock()), emptyToNull(l.getLocation()), ProductRestMapper.stockStatus(l.getStockStatus()),
            l.getVersion());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
