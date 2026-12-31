package com.sanigest.catalog.inventory.mappers;

import static com.sanigest.catalog.utils.ContractValues.REQUIRED;
import static com.sanigest.catalog.utils.ContractValues.nameOrUnspecified;
import static com.sanigest.catalog.utils.ContractValues.orEmpty;
import static com.sanigest.catalog.utils.ContractValues.parseUuid;
import static com.sanigest.catalog.utils.ContractValues.quantity;
import static com.sanigest.catalog.utils.ContractValues.requiredQuantity;
import static com.sanigest.catalog.utils.ContractValues.timestamp;
import static com.sanigest.catalog.utils.ContractValues.toDomain;
import static com.sanigest.catalog.utils.Texts.blankToNull;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.StockMovement;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.StockReservation;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.contract.catalog.v1.StockShortage;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

/** Translates between the inventory's gRPC contract and the domain, and validates the <b>form</b>. */
@Component
public class InventoryGrpcMapper {

    private final Validator validator;

    public InventoryGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    public static long companyId(long value) {
        if (value <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        return value;
    }

    /** An id that is not a UUID does not identify any item: NOT_FOUND, like any other nonexistent one. */
    private static UUID productId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductService.NOT_FOUND);
        }
        return id;
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public StockMovementQuery toQuery(ListStockMovementsRequest request) {
        var query = new StockMovementQuery(request.getCompanyId(), productId(request.getProductId()), request.getPage(),
            request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        var errors = new ValidationErrors();
        errors.validate(validator, query);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return query;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public StockReservation toReservation(ReserveStockRequest request) {
        long companyId = companyId(request.getCompanyId());
        UUID id = toReservationId(request.getReservationId());
        var errors = new ValidationErrors();
        if (request.getLinesCount() == 0 || request.getLinesCount() > StockReservation.MAX_LINES) {
            errors.reject("lines", "Debe tener entre 1 y " + StockReservation.MAX_LINES + " elementos");
        }
        var quantities = new LinkedHashMap<UUID, BigDecimal>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            UUID productId = parseUuid(line.getProductId());
            BigDecimal quantity = quantity(line.getQuantity(), "lines[" + i + "].quantity", errors);
            if (productId == null) {
                errors.reject("lines[" + i + "].productId", "Debe ser un UUID");
            } else if (quantity == null || quantity.signum() == 0) {
                errors.reject("lines[" + i + "].quantity", "Debe ser mayor que 0");
            } else if (quantities.putIfAbsent(productId, quantity) != null) {
                errors.reject("lines[" + i + "].productId", "Está repetido");
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return new StockReservation(companyId, id, quantities);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public AdjustStockCommand toCommand(AdjustStockRequest request) {
        long companyId = companyId(request.getCompanyId());
        var errors = new ValidationErrors();
        UUID key = parseUuid(request.getIdempotencyKey());
        if (key == null) errors.reject("Idempotency-Key", "Debe ser un UUID");
        var reason = toDomain(StockAdjustmentReason.class, request.getReason(), "STOCK_ADJUSTMENT_REASON_", null, "reason", errors);
        if (reason == null && !errors.hasErrors()) errors.reject("reason", REQUIRED);
        String notes = blankToNull(request.getNotes());
        if (notes != null && notes.length() > AdjustStockCommand.MAX_NOTES) {
            errors.reject("notes", "No debe superar " + AdjustStockCommand.MAX_NOTES + " caracteres");
        }
        if (request.getLinesCount() == 0 || request.getLinesCount() > AdjustStockCommand.MAX_LINES) {
            errors.reject("lines", "Debe tener entre 1 y " + AdjustStockCommand.MAX_LINES + " elementos");
        }
        var lines = new ArrayList<AdjustStockCommand.Line>();
        var seen = new HashSet<UUID>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            String path = "lines[" + i + "].";
            UUID productId = parseUuid(line.getProductId());
            if (productId == null) errors.reject(path + "productId", "Debe ser un UUID");
            else if (!seen.add(productId)) errors.reject(path + "productId", "Está repetido");
            lines.add(new AdjustStockCommand.Line(productId,
                requiredQuantity(line.getExpectedStock(), path + "expectedStock", errors),
                requiredQuantity(line.getCountedStock(), path + "countedStock", errors)));
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return new AdjustStockCommand(companyId, key, reason, notes, lines);
    }

    public StockAdjustmentResponse toResponse(StockAdjustment adjustment) {
        return StockAdjustmentResponse.newBuilder().setId(adjustment.id().toString()).setNumber(adjustment.number())
            .setCountedProducts(adjustment.counted()).setChangedProducts(adjustment.changed())
            .setCreatedAt(timestamp(adjustment.createdAt())).build();
    }

    public UUID toReservationId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "reservationId: Debe ser un UUID");
        }
        return id;
    }

    public ReserveStockResponse toResponse(Map<UUID, BigDecimal> shortages) {
        var response = ReserveStockResponse.newBuilder();
        shortages.forEach((productId, available) -> response.addShortages(StockShortage.newBuilder()
            .setProductId(productId.toString()).setAvailable(available.stripTrailingZeros().toPlainString())));
        return response.build();
    }

    public ListStockMovementsResponse toMovementsResponse(PageResult<StockMovement> page) {
        return ListStockMovementsResponse.newBuilder()
            .addAllMovements(page.items().stream().map(InventoryGrpcMapper::movement).toList())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    private static com.sanigest.contract.catalog.v1.StockMovement movement(StockMovement m) {
        return com.sanigest.contract.catalog.v1.StockMovement.newBuilder()
            .setId(Long.toString(m.id()))
            .setKind(StockMovementKind.valueOf("STOCK_MOVEMENT_KIND_" + m.kind().name()))
            .setQuantity(quantity(m.quantity()))
            .setStockAfter(quantity(m.stockAfter()))
            .setDocumentId(m.documentId() == null ? "" : m.documentId().toString())
            .setDocumentNumber(orEmpty(m.documentNumber()))
            .setOccurredAt(timestamp(m.occurredAt()))
            .setAdjustmentReason(com.sanigest.contract.catalog.v1.StockAdjustmentReason.valueOf(
                "STOCK_ADJUSTMENT_REASON_" + nameOrUnspecified(m.reason())))
            .setNotes(orEmpty(m.notes()))
            .build();
    }
}
