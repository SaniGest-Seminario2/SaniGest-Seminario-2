package com.sanigest.catalog.inventory.mappers;

import static com.sanigest.catalog.utils.ContractValues.*;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.inventory.dtos.LotQuantity;
import com.sanigest.catalog.inventory.dtos.SaveStockTransferCommand;
import com.sanigest.catalog.inventory.dtos.StockTransfer;
import com.sanigest.catalog.inventory.dtos.StockTransferAction;
import com.sanigest.catalog.inventory.dtos.StockTransferQuery;
import com.sanigest.catalog.inventory.enums.StockTransferStatus;
import com.sanigest.catalog.inventory.exceptions.StockTransferErrors;
import com.sanigest.contract.catalog.v1.ListStockTransfersRequest;
import com.sanigest.contract.catalog.v1.ListStockTransfersResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.StockTransferActionRequest;
import com.sanigest.contract.catalog.v1.StockTransferDraft;
import com.sanigest.contract.catalog.v1.StockTransferLine;
import com.sanigest.contract.catalog.v1.StockTransferQuantity;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.SerialNumbers;
import com.sanigest.validation.ValidationErrors;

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
        UUID from = warehouse(draft.getFromWarehouseId(), "fromWarehouseId", errors);
        UUID to = warehouse(draft.getToWarehouseId(), "toWarehouseId", errors);
        String notes = text(draft.getNotes(), "notes", errors);
        var lines = lines(draft.getLinesList(), errors);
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
        var lines = lines(quantities, errors);
        throwIfAny(errors);
        return lines;
    }

    public String toReason(String value) {
        var errors = new ValidationErrors();
        String reason = text(value, "reason", errors);
        if (reason == null) errors.reject("reason", REQUIRED);
        throwIfAny(errors);
        return reason;
    }

    private static UUID warehouse(String value, String field, ValidationErrors errors) {
        UUID id = parseUuid(value);
        if (id == null) errors.reject(field, value.isBlank() ? REQUIRED : "mustBeUuid");
        return id;
    }

    private static String text(String value, String field, ValidationErrors errors) {
        String text = value.strip();
        if (text.length() > SaveStockTransferCommand.MAX_NOTES) {
            errors.reject(field, "maxCharactersExceeded(max=" + SaveStockTransferCommand.MAX_NOTES + ")");
        }
        return text.isEmpty() ? null : text;
    }

    private static List<SaveStockTransferCommand.Line> lines(List<StockTransferQuantity> quantities, ValidationErrors errors) {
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
            String lot = InventoryGrpcMapper.lot(quantities.get(i).getLot());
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

    public com.sanigest.contract.catalog.v1.StockTransfer toResponse(StockTransfer t) {
        var builder = com.sanigest.contract.catalog.v1.StockTransfer.newBuilder().setId(t.id().toString()).setNumber(t.number())
            .setFromWarehouseId(t.fromWarehouseId().toString()).setToWarehouseId(t.toWarehouseId().toString())
            .setStatus(com.sanigest.contract.catalog.v1.StockTransferStatus.valueOf(STATUS + t.status().name()))
            .setNotes(orEmpty(t.notes())).setCloseReason(orEmpty(t.closeReason())).setAdjustmentNumber(orEmpty(t.adjustmentNumber()))
            .setCreatedAt(timestamp(t.createdAt())).setVersion(t.version()).setLineCount(t.lineCount());
        if (t.sentAt() != null) builder.setSentAt(timestamp(t.sentAt()));
        if (t.receivedAt() != null) builder.setReceivedAt(timestamp(t.receivedAt()));
        t.lines().forEach(line -> builder.addLines(StockTransferLine.newBuilder().setProductId(line.productId().toString())
            .setProductName(line.productName()).setSku(line.sku()).setUnit(ProductUnit.valueOf("PRODUCT_UNIT_" + line.unit().name()))
            .setQuantity(quantity(line.quantity())).setReceived(quantity(line.received()))
            .setLot(orEmpty(line.lot())).addAllSerials(line.serials()).addAllReceivedSerials(line.receivedSerials())));
        return builder.build();
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
