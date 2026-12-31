package com.sanigest.gateway.mappers;

import com.sanigest.contract.catalog.v1.ListStockTransfersResponse;
import com.sanigest.contract.catalog.v1.StockTransfer;
import com.sanigest.contract.catalog.v1.StockTransferLine;
import com.sanigest.contract.catalog.v1.StockTransferStatus;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.StockTransferBody;
import com.sanigest.gateway.dtos.StockTransferLineBody;

/** REST ↔ gRPC translation of the transfers between warehouses. */
public final class StockTransferRestMapper {

    public static final String STATUSES = "DRAFT, IN_TRANSIT, RECEIVED, CANCELLED";
    private static final String STATUS = "STOCK_TRANSFER_STATUS_";

    private StockTransferRestMapper() {}

    /** {@code null} if it is not one of {@link #STATUSES}. */
    public static StockTransferStatus parseStatus(String value) {
        return ProductRestMapper.parse(value, STATUS, StockTransferStatus.class);
    }

    public static PageBody<StockTransferBody> page(ListStockTransfersResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getTransfersList().stream().map(StockTransferRestMapper::transfer).toList(), page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static StockTransferBody transfer(StockTransfer t) {
        return new StockTransferBody(t.getId(), t.getNumber(), t.getFromWarehouseId(), t.getToWarehouseId(),
            t.getStatus().name().substring(STATUS.length()), emptyToNull(t.getNotes()), emptyToNull(t.getCloseReason()),
            emptyToNull(t.getAdjustmentNumber()), ProductRestMapper.instant(t.getCreatedAt()),
            t.hasSentAt() ? ProductRestMapper.instant(t.getSentAt()) : null,
            t.hasReceivedAt() ? ProductRestMapper.instant(t.getReceivedAt()) : null, t.getVersion(), t.getLineCount(),
            t.getLinesList().stream().map(StockTransferRestMapper::line).toList());
    }

    private static StockTransferLineBody line(StockTransferLine l) {
        return new StockTransferLineBody(l.getProductId(), l.getProductName(), l.getSku(), ProductRestMapper.unit(l.getUnit()),
            l.getQuantity(), l.getReceived(), emptyToNull(l.getLot()), l.getSerialsList(), l.getReceivedSerialsList());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
