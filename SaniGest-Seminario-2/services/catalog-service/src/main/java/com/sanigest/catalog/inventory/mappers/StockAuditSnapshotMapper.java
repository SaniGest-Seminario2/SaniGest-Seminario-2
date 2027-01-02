package com.sanigest.catalog.inventory.mappers;

import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.dtos.view.StockRevaluation;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.contract.audit.event.DocumentSnapshot;
import com.sanigest.contract.audit.event.LineDescription;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * What the audit log compares of each document of the inventory. The codes of the fields are part of what is stored: the
 * screens translate them, so they are not renamed.
 */
public final class StockAuditSnapshotMapper {

    private StockAuditSnapshotMapper() {}

    public static DocumentSnapshot of(Warehouse warehouse) {
        return new DocumentSnapshot()
            .with("code", warehouse.code())
            .with("name", warehouse.name())
            .with("address", warehouse.address())
            .with("active", warehouse.active())
            .with("isDefault", warehouse.isDefault());
    }

    public static DocumentSnapshot of(StockTransfer transfer) {
        var snapshot = new DocumentSnapshot()
            .with("status", transfer.status())
            .with("fromWarehouseId", transfer.fromWarehouseId())
            .with("toWarehouseId", transfer.toWarehouseId())
            .with("adjustmentNumber", transfer.adjustmentNumber())
            .with("notes", transfer.notes());
        for (var line : transfer.lines()) {
            snapshot.withLine("lines", line.productId(), new LineDescription(line.productName()).quantity(line.quantity())
                .lot(line.lot()).serials(line.serials()));
            if (line.received().signum() > 0) {
                snapshot.withLine("received", line.productId(), new LineDescription(line.productName())
                    .quantity(line.received()).serials(line.receivedSerials()));
            }
        }
        return snapshot;
    }

    /** Limits and location of a product in a warehouse. */
    public static DocumentSnapshot of(StockLevel level) {
        return new DocumentSnapshot()
            .with("minStock", level.minStock())
            .with("maxStock", level.maxStock())
            .with("location", level.location());
    }

    /** What the system said that there was. */
    public static DocumentSnapshot ofExpected(AdjustStockCommand command, Map<UUID, String> productNames) {
        return addLines(new DocumentSnapshot(), command, productNames, AdjustStockCommand.Line::expected);
    }

    /** What there is. The lines without a difference are the same as in {@link #ofExpected}, so they are not told. */
    public static DocumentSnapshot ofCounted(AdjustStockCommand command, UUID warehouseId, Map<UUID, String> productNames) {
        var snapshot = new DocumentSnapshot()
            .with("adjustmentReason", command.reason())
            .with("warehouseId", warehouseId);
        return addLines(snapshot, command, productNames, AdjustStockCommand.Line::counted);
    }

    public static DocumentSnapshot ofPreviousValue(StockRevaluation revaluation) {
        return new DocumentSnapshot()
            .with("averageCost", revaluation.previousUnitCost())
            .with("inventoryValue", revaluation.previousValue());
    }

    public static DocumentSnapshot of(StockRevaluation revaluation) {
        return new DocumentSnapshot()
            .with("averageCost", revaluation.unitCost())
            .with("inventoryValue", revaluation.value())
            .with("revaluationNumber", revaluation.number());
    }

    private static DocumentSnapshot addLines(DocumentSnapshot snapshot, AdjustStockCommand command,
            Map<UUID, String> productNames, Function<AdjustStockCommand.Line, BigDecimal> quantity) {
        for (var line : command.lines()) {
            snapshot.withLine("lines", line.productId(), new LineDescription(productNames.get(line.productId()))
                .quantity(quantity.apply(line)).lot(line.lot()));
        }
        return snapshot;
    }
}
