package com.sanigest.catalog.inventory.mappers;

import static com.sanigest.catalog.mappers.ContractValues.*;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.inventory.dtos.command.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.query.StockTransferQuery;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.StockTransfer;
import com.sanigest.catalog.inventory.dtos.view.StockTransferAction;
import com.sanigest.catalog.inventory.enums.status.StockTransferStatus;
import com.sanigest.catalog.inventory.exceptions.StockTransferErrors;
import com.sanigest.contract.catalog.v1.ListStockTransfersRequest;
import com.sanigest.contract.catalog.v1.ListStockTransfersResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockTransferActionRequest;
import com.sanigest.contract.catalog.v1.StockTransferDraft;
import com.sanigest.contract.catalog.v1.StockTransferLine;
import com.sanigest.contract.catalog.v1.StockTransferQuantity;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates between the gRPC contract of the transfers and the domain, and validates the <b>form</b>. */
@Component
public class StockTransferGrpcMapper {

    private static final String STATUS = "STOCK_TRANSFER_STATUS_";

    private final Validator validator;

    public StockTransferGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    /** An id that is not a UUID does not identify any transfer: NOT_FOUND, like any other nonexistent one. */
    public UUID toId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.NOT_FOUND, StockTransferErrors.NOT_FOUND);
        }
        return id;
    }

    public StockTransferQuery toQuery(ListStockTransfersRequest request) {
        var errors = new ValidationErrors();
        var query = new StockTransferQuery(request.getCompanyId(),
            toDomain(StockTransferStatus.class, request.getStatus(), STATUS, null, "status", errors), request.getPage(),
            request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        errors.validate(validator, query);
        throwIfAny(errors);
        return query;
    }

    public SaveStockTransferCommand toCommand(long companyId, StockTransferDraft draft) {
        InventoryGrpcMapper.companyId(companyId);
        var errors = new ValidationErrors();
        UUID from = parseWarehouse(draft.getFromWarehouseId(), "fromWarehouseId", errors);
        UUID to = parseWarehouse(draft.getToWarehouseId(), "toWarehouseId", errors);
        String notes = parseNotes(draft.getNotes(), "notes", errors);
        var lines = toLines(draft.getLinesList(), errors);
        throwIfAny(errors);
        return new SaveStockTransferCommand(companyId, from, to, notes, lines);
    }

    public UUID toKey(String value) {
        UUID key = parseUuid(value);
        if (key == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "Idempotency-Key: mustBeUuid");
        }
        return key;
    }

    public StockTransferAction toAction(StockTransferActionRequest request) {
        return new StockTransferAction(InventoryGrpcMapper.companyId(request.getCompanyId()), toId(request.getTransferId()),
            toKey(request.getIdempotencyKey()), request.getVersion());
    }

    public List<SaveStockTransferCommand.Line> toArrived(List<StockTransferQuantity> quantities) {
        var errors = new ValidationErrors();
        var lines = toLines(quantities, errors);
        throwIfAny(errors);
        return lines;
    }

    public String toReason(String value) {
        var errors = new ValidationErrors();
        String reason = parseNotes(value, "reason", errors);
        if (reason == null) errors.reject("reason", REQUIRED);
        throwIfAny(errors);
        return reason;
    }

    private static UUID parseWarehouse(String value, String field, ValidationErrors errors) {
        UUID id = parseUuid(value);
        if (id == null) errors.reject(field, value.isBlank() ? REQUIRED : "mustBeUuid");
        return id;
    }

    private static String parseNotes(String value, String field, ValidationErrors errors) {
        String text = value.strip();
        if (text.length() > SaveStockTransferCommand.MAX_NOTES) {
            errors.reject(field, "maxCharactersExceeded(max=" + SaveStockTransferCommand.MAX_NOTES + ")");
        }
        return text.isEmpty() ? null : text;
    }

    private static List<SaveStockTransferCommand.Line> toLines(List<StockTransferQuantity> quantities,
        ValidationErrors errors) {
        if (quantities.isEmpty() || quantities.size() > SaveStockTransferCommand.MAX_LINES) {
            errors.reject("lines", "itemsBetween(min=1|max=" + SaveStockTransferCommand.MAX_LINES + ")");
        }
        var lines = new ArrayList<SaveStockTransferCommand.Line>();
        var seen = new HashSet<UUID>();
        for (int i = 0; i < quantities.size(); i++) {
            String path = "lines[" + i + "].";
            UUID productId = parseUuid(quantities.get(i).getProductId());
            if (productId == null) errors.reject(path + "productId", "mustBeUuid");
            else if (!seen.add(productId)) errors.reject(path + "productId", "repeated");
            BigDecimal quantity = requiredQuantity(quantities.get(i).getQuantity(), path + "quantity", errors);
            if (quantity != null && quantity.signum() == 0) errors.reject(path + "quantity", "greaterThan(min=0)");
            String lot = InventoryGrpcMapper.normalizeLot(quantities.get(i).getLot());
            if (lot.length() > LotQuantity.MAX_LOT) errors.reject(path + "lot", "maxCharactersExceeded(max=" + LotQuantity.MAX_LOT + ")");
            lines.add(new SaveStockTransferCommand.Line(productId, quantity, lot.isEmpty() ? null : lot,
                SerialNumbers.parse(quantities.get(i).getSerialsList(), path + "serials", errors)));
        }
        return lines;
    }

    public ListStockTransfersResponse toResponse(PageResult<StockTransfer> page) {
        return ListStockTransfersResponse.newBuilder().addAllTransfers(page.items().stream().map(this::toResponse).toList())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size()).setTotalElements(page.totalElements())
                .setTotalPages(page.totalPages()))
            .build();
    }

    public com.sanigest.contract.catalog.v1.StockTransfer toResponse(StockTransfer stockTransfer) {
        var builder = com.sanigest.contract.catalog.v1.StockTransfer.newBuilder().setId(stockTransfer.id().toString())
            .setNumber(stockTransfer.number())
            .setFromWarehouseId(stockTransfer.fromWarehouseId().toString())
            .setToWarehouseId(stockTransfer.toWarehouseId().toString())
            .setStatus(com.sanigest.contract.catalog.v1.StockTransferStatus.valueOf(STATUS + stockTransfer.status()
                .name()))
            .setNotes(orEmpty(stockTransfer.notes())).setCloseReason(orEmpty(stockTransfer.closeReason()))
            .setAdjustmentNumber(orEmpty(stockTransfer.adjustmentNumber()))
            .setCreatedAt(toTimestamp(stockTransfer.createdAt())).setVersion(stockTransfer.version())
            .setLineCount(stockTransfer.lineCount());
        if (stockTransfer.sentAt() != null) builder.setSentAt(toTimestamp(stockTransfer.sentAt()));
        if (stockTransfer.receivedAt() != null) builder.setReceivedAt(toTimestamp(stockTransfer.receivedAt()));
        stockTransfer.lines().forEach(line -> builder.addLines(StockTransferLine.newBuilder()
            .setProductId(line.productId().toString())
            .setProductName(line.productName()).setSku(line.sku()).setUnit(ProductUnit.valueOf("PRODUCT_UNIT_" + line.unit().name()))
            .setQuantity(formatQuantity(line.quantity())).setReceived(formatQuantity(line.received()))
            .setLot(orEmpty(line.lot())).addAllSerials(line.serials()).addAllReceivedSerials(line.receivedSerials())));
        return builder.build();
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
