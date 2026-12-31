package com.sanigest.catalog.inventory.mappers;

import static com.sanigest.catalog.utils.ContractValues.REQUIRED;
import static com.sanigest.catalog.utils.ContractValues.nameOrUnspecified;
import static com.sanigest.catalog.utils.ContractValues.orEmpty;
import static com.sanigest.catalog.utils.ContractValues.parseUuid;
import static com.sanigest.catalog.utils.ContractValues.quantity;
import static com.sanigest.catalog.utils.ContractValues.requiredQuantity;
import static com.sanigest.catalog.utils.ContractValues.requiredStock;
import static com.sanigest.catalog.utils.ContractValues.timestamp;
import static com.sanigest.catalog.utils.ContractValues.toDomain;
import static com.sanigest.catalog.utils.Texts.blankToNull;

import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.enums.StockStatus;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.StockLevel;
import com.sanigest.catalog.inventory.dtos.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.StockMovement;
import com.sanigest.catalog.inventory.dtos.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.StockReservation;
import com.sanigest.catalog.inventory.dtos.Warehouse;
import com.sanigest.catalog.inventory.enums.StockAdjustmentReason;
import com.sanigest.catalog.inventory.service.WarehouseService;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateWarehouseRequest;
import com.sanigest.contract.catalog.v1.GetWarehouseRequest;
import com.sanigest.contract.catalog.v1.ListStockLevelsRequest;
import com.sanigest.contract.catalog.v1.ListStockLevelsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.contract.catalog.v1.StockShortage;
import com.sanigest.contract.catalog.v1.UpdateStockLevelRequest;
import com.sanigest.contract.catalog.v1.UpdateWarehouseRequest;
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
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/** Translates between the inventory's gRPC contract and the domain, and validates the <b>form</b>. */
@Component
public class InventoryGrpcMapper {

    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9._/-]+");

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
        UUID warehouseId = optionalUuid(request.getWarehouseId(), "warehouseId", errors);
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
        return new StockReservation(companyId, warehouseId, id, quantities);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public AdjustStockCommand toCommand(AdjustStockRequest request) {
        long companyId = companyId(request.getCompanyId());
        var errors = new ValidationErrors();
        UUID key = parseUuid(request.getIdempotencyKey());
        if (key == null) errors.reject("Idempotency-Key", "Debe ser un UUID");
        var reason = toDomain(StockAdjustmentReason.class, request.getReason(), "STOCK_ADJUSTMENT_REASON_", null, "reason", errors);
        if (reason == null && !errors.hasErrors()) errors.reject("reason", REQUIRED);
        UUID warehouseId = optionalUuid(request.getWarehouseId(), "warehouseId", errors);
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
                requiredStock(line.getExpectedStock(), path + "expectedStock", errors),
                requiredQuantity(line.getCountedStock(), path + "countedStock", errors)));
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return new AdjustStockCommand(companyId, warehouseId, key, reason, notes, lines);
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
            .setPage(pageInfo(page))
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
            .setWarehouseId(m.warehouseId().toString())
            .setMissing(m.missing() == null ? "" : quantity(m.missing()))
            .build();
    }

    // === Warehouses and stock by warehouse ===

    public SaveWarehouseCommand toCommand(CreateWarehouseRequest request) {
        var errors = new ValidationErrors();
        var values = warehouse(request.getCompanyId(), request.getCode(), request.getName(), request.getAddress(), true,
            false, errors);
        if (values.name() == null) errors.reject("name", REQUIRED);
        throwIfAny(errors);
        return values;
    }

    public SaveWarehouseCommand toCommand(UpdateWarehouseRequest request) {
        var errors = new ValidationErrors();
        var values = warehouse(request.getCompanyId(), request.getCode(), request.getName(), request.getAddress(),
            request.getActive(), request.getIsDefault(), errors);
        throwIfAny(errors);
        return values;
    }

    private static SaveWarehouseCommand warehouse(long companyId, String code, String name, String address, boolean active,
            boolean isDefault, ValidationErrors errors) {
        var values = new SaveWarehouseCommand(companyId(companyId), code.strip(), blankToNull(name), blankToNull(address),
            active, isDefault);
        if (values.code().isEmpty()) errors.reject("code", REQUIRED);
        else if (values.code().length() > SaveWarehouseCommand.MAX_CODE) {
            errors.reject("code", tooLong(SaveWarehouseCommand.MAX_CODE));
        } else if (!CODE.matcher(values.code()).matches()) {
            errors.reject("code", "Solo admite letras, números, punto, guion, guion bajo y /");
        }
        maxLength("name", values.name(), SaveWarehouseCommand.MAX_NAME, errors);
        maxLength("address", values.address(), SaveWarehouseCommand.MAX_ADDRESS, errors);
        return values;
    }

    /** @return {@code null}: the default one */
    public UUID toWarehouseId(GetWarehouseRequest request) {
        var errors = new ValidationErrors();
        UUID id = optionalUuid(request.getWarehouseId(), "warehouseId", errors);
        throwIfAny(errors);
        return id;
    }

    /** An id that is not a UUID does not identify any warehouse: NOT_FOUND, like any other nonexistent one. */
    public UUID toWarehouseId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.NOT_FOUND, WarehouseService.NOT_FOUND);
        }
        return id;
    }

    public com.sanigest.contract.catalog.v1.Warehouse toResponse(Warehouse w) {
        return com.sanigest.contract.catalog.v1.Warehouse.newBuilder().setId(w.id().toString()).setCompanyId(w.companyId())
            .setCode(w.code()).setName(orEmpty(w.name())).setAddress(orEmpty(w.address())).setActive(w.active())
            .setIsDefault(w.isDefault()).setVersion(w.version()).build();
    }

    public StockLevelQuery toQuery(ListStockLevelsRequest request) {
        var errors = new ValidationErrors();
        var query = new StockLevelQuery(request.getCompanyId(),
            optionalUuid(request.getWarehouseId(), "warehouseId", errors),
            optionalUuid(request.getProductId(), "productId", errors), request.getQuery().strip(),
            toDomain(StockStatus.class, request.getStockStatus(), "STOCK_STATUS_", null, "stockStatus", errors),
            request.getAllProducts(), request.getPage(), request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        errors.validate(validator, query);
        throwIfAny(errors);
        return query;
    }

    public StockSettings toSettings(UpdateStockLevelRequest request) {
        long companyId = companyId(request.getCompanyId());
        UUID productId = productId(request.getProductId());
        var errors = new ValidationErrors();
        var settings = new StockSettings(companyId, productId, requiredQuantity(request.getMinStock(), "minStock", errors),
            quantity(request.getMaxStock(), "maxStock", errors), blankToNull(request.getLocation()));
        if (settings.minStock() != null && settings.maxStock() != null
                && settings.maxStock().compareTo(settings.minStock()) < 0) {
            errors.reject("maxStock", "Debe ser mayor o igual que el stock mínimo");
        }
        maxLength("location", settings.location(), 150, errors);
        throwIfAny(errors);
        return settings;
    }

    public com.sanigest.contract.catalog.v1.StockLevel toResponse(StockLevel level) {
        return com.sanigest.contract.catalog.v1.StockLevel.newBuilder()
            .setProductId(level.productId().toString()).setProductName(level.productName()).setSku(level.sku())
            .setUnit(ProductUnit.valueOf("PRODUCT_UNIT_" + level.unit().name()))
            .setWarehouseId(level.warehouseId().toString())
            .setOnHand(quantity(level.onHand())).setReserved(quantity(level.reserved()))
            .setAvailable(quantity(level.available())).setMinStock(quantity(level.minStock()))
            .setMaxStock(quantity(level.maxStock())).setLocation(orEmpty(level.location()))
            .setStockStatus(com.sanigest.contract.catalog.v1.StockStatus.valueOf("STOCK_STATUS_" + level.status().name()))
            .setVersion(level.version()).build();
    }

    public ListStockLevelsResponse toLevelsResponse(PageResult<StockLevel> page) {
        return ListStockLevelsResponse.newBuilder().addAllLevels(page.items().stream().map(this::toResponse).toList())
            .setPage(pageInfo(page)).build();
    }

    private static PageInfo pageInfo(PageResult<?> page) {
        return PageInfo.newBuilder().setPage(page.page()).setSize(page.size()).setTotalElements(page.totalElements())
            .setTotalPages(page.totalPages()).build();
    }

    private static UUID optionalUuid(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        UUID id = parseUuid(value);
        if (id == null) errors.reject(field, "Debe ser un UUID");
        return id;
    }

    private static void maxLength(String field, String value, int max, ValidationErrors errors) {
        if (value != null && value.length() > max) errors.reject(field, tooLong(max));
    }

    private static String tooLong(int max) {
        return "No debe superar " + max + " caracteres";
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
