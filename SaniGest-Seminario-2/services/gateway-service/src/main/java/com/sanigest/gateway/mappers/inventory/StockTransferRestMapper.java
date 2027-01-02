package com.sanigest.gateway.mappers.inventory;

import com.sanigest.contract.catalog.v1.ListStockTransfersResponse;
import com.sanigest.contract.catalog.v1.StockTransfer;
import com.sanigest.contract.catalog.v1.StockTransferLine;
import com.sanigest.contract.catalog.v1.StockTransferStatus;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.StockTransferBody;
import com.sanigest.gateway.dtos.inventory.StockTransferLineBody;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;

/** REST ↔ gRPC translation of the transfers between warehouses. */
public final class StockTransferRestMapper {

    public static final String STATUSES = "DRAFT, IN_TRANSIT, RECEIVED, CANCELLED";
    private static final String STATUS = "STOCK_TRANSFER_STATUS_";

    private StockTransferRestMapper() {}

    /** {@code null} if it is not one of {@link #STATUSES}. */
    public static StockTransferStatus parseStatus(String value) {
        return ProductRestMapper.parse(value, STATUS, StockTransferStatus.class);
    }

    public static PageBody<StockTransferBody> toPage(ListStockTransfersResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getTransfersList().stream().map(StockTransferRestMapper::transfer).toList(),
            page.getPage(),
            page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    public static StockTransferBody transfer(StockTransfer stockTransfer) {
        return new StockTransferBody(stockTransfer.getId(), stockTransfer.getNumber(),
            stockTransfer.getFromWarehouseId(), stockTransfer.getToWarehouseId(),
            stockTransfer.getStatus().name().substring(STATUS.length()), emptyToNull(stockTransfer.getNotes()),
            emptyToNull(stockTransfer.getCloseReason()),
            emptyToNull(stockTransfer.getAdjustmentNumber()), ProductRestMapper.toInstant(stockTransfer.getCreatedAt()),
            stockTransfer.hasSentAt() ? ProductRestMapper.toInstant(stockTransfer.getSentAt()) : null,
            stockTransfer.hasReceivedAt() ? ProductRestMapper.toInstant(stockTransfer.getReceivedAt()) : null,
            stockTransfer.getVersion(), stockTransfer.getLineCount(),
            stockTransfer.getLinesList().stream().map(StockTransferRestMapper::toLine).toList());
    }

    private static StockTransferLineBody toLine(StockTransferLine candidate) {
        return new StockTransferLineBody(candidate.getProductId(), candidate.getProductName(), candidate.getSku(),
            ProductRestMapper.toUnit(candidate.getUnit()),
            candidate.getQuantity(), candidate.getReceived(), emptyToNull(candidate.getLot()),
            candidate.getSerialsList(), candidate.getReceivedSerialsList());
    }

    private static String emptyToNull(String value) {
        return value.isEmpty() ? null : value;
    }
}
