package com.sanigest.catalog.inventory.mappers;

import static com.sanigest.catalog.mappers.ContractValues.REQUIRED;
import static com.sanigest.catalog.mappers.ContractValues.formatAmount;
import static com.sanigest.catalog.mappers.ContractValues.parseDate;
import static com.sanigest.catalog.mappers.ContractValues.parseMoney;
import static com.sanigest.catalog.mappers.ContractValues.nameOrUnspecified;
import static com.sanigest.catalog.mappers.ContractValues.orEmpty;
import static com.sanigest.catalog.mappers.ContractValues.parseUuid;
import static com.sanigest.catalog.mappers.ContractValues.formatQuantity;
import static com.sanigest.catalog.mappers.ContractValues.parseQuantity;
import static com.sanigest.catalog.mappers.ContractValues.requiredQuantity;
import static com.sanigest.catalog.mappers.ContractValues.requiredStock;
import static com.sanigest.catalog.mappers.ContractValues.toTimestamp;
import static com.sanigest.catalog.mappers.ContractValues.toDomain;
import static com.sanigest.catalog.mappers.ContractValues.unitCost;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.inventory.StockSettings;
import com.sanigest.catalog.inventory.dtos.command.AdjustStockCommand;
import com.sanigest.catalog.inventory.dtos.command.RevalueStockCommand;
import com.sanigest.catalog.inventory.dtos.command.SaveWarehouseCommand;
import com.sanigest.catalog.inventory.dtos.query.KardexQuery;
import com.sanigest.catalog.inventory.dtos.query.StockLevelQuery;
import com.sanigest.catalog.inventory.dtos.query.StockLotQuery;
import com.sanigest.catalog.inventory.dtos.query.StockMovementQuery;
import com.sanigest.catalog.inventory.dtos.query.StockSerialQuery;
import com.sanigest.catalog.inventory.dtos.view.Kardex;
import com.sanigest.catalog.inventory.dtos.view.LotQuantity;
import com.sanigest.catalog.inventory.dtos.view.MovedLot;
import com.sanigest.catalog.inventory.dtos.view.StockAdjustment;
import com.sanigest.catalog.inventory.dtos.view.StockLevel;
import com.sanigest.catalog.inventory.dtos.view.StockLot;
import com.sanigest.catalog.inventory.dtos.view.StockMovement;
import com.sanigest.catalog.inventory.dtos.view.StockReservation;
import com.sanigest.catalog.inventory.dtos.view.StockRevaluation;
import com.sanigest.catalog.inventory.dtos.view.StockSerial;
import com.sanigest.catalog.inventory.dtos.view.Warehouse;
import com.sanigest.catalog.inventory.enums.category.StockAdjustmentReason;
import com.sanigest.catalog.inventory.exceptions.WarehouseErrors;
import com.sanigest.catalog.inventory.utils.export.KardexCsv;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateWarehouseRequest;
import com.sanigest.contract.catalog.v1.ExportKardexRequest;
import com.sanigest.contract.catalog.v1.FindStockedSerialsResponse;
import com.sanigest.contract.catalog.v1.GetKardexRequest;
import com.sanigest.contract.catalog.v1.GetKardexResponse;
import com.sanigest.contract.catalog.v1.GetWarehouseRequest;
import com.sanigest.contract.catalog.v1.KardexBalance;
import com.sanigest.contract.catalog.v1.KardexEntry;
import com.sanigest.contract.catalog.v1.KardexExport;
import com.sanigest.contract.catalog.v1.ListStockLevelsRequest;
import com.sanigest.contract.catalog.v1.ListStockLevelsResponse;
import com.sanigest.contract.catalog.v1.ListStockLotsRequest;
import com.sanigest.contract.catalog.v1.ListStockLotsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ListStockSerialsRequest;
import com.sanigest.contract.catalog.v1.ListStockSerialsResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.RevalueStockRequest;
import com.sanigest.contract.catalog.v1.SerialStatus;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.contract.catalog.v1.StockMovementLot;
import com.sanigest.contract.catalog.v1.StockReservationLine;
import com.sanigest.contract.catalog.v1.StockRevaluationResponse;
import com.sanigest.contract.catalog.v1.StockShortage;
import com.sanigest.contract.catalog.v1.StockedSerial;
import com.sanigest.contract.catalog.v1.UpdateStockLevelRequest;
import com.sanigest.contract.catalog.v1.UpdateWarehouseRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;
import com.sanigest.validation.format.SerialNumbers;
import com.sanigest.validation.utils.text.Languages;

import com.google.protobuf.ByteString;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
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
    public static UUID productId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductErrors.NOT_FOUND);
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
            errors.reject("lines", "itemsBetween(min=1|max=" + StockReservation.MAX_LINES + ")");
        }
        var quantities = new LinkedHashMap<UUID, BigDecimal>();
        var lots = new LinkedHashMap<UUID, List<LotQuantity>>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            UUID productId = parseUuid(line.getProductId());
            BigDecimal quantity = parseQuantity(line.getQuantity(), "lines[" + i + "].quantity", errors);
            if (productId == null) {
                errors.reject("lines[" + i + "].productId", "mustBeUuid");
            } else if (quantity == null || quantity.signum() == 0) {
                errors.reject("lines[" + i + "].quantity", "greaterThan(min=0)");
            } else if (quantities.putIfAbsent(productId, quantity) != null) {
                errors.reject("lines[" + i + "].productId", "repeated");
            } else {
                lots.put(productId, parseChosenLots(line, quantity, "lines[" + i + "].lots", errors));
            }
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return new StockReservation(companyId, warehouseId, id, quantities, lots);
    }

    private static List<LotQuantity> parseChosenLots(StockReservationLine line, BigDecimal most, String field,
        ValidationErrors errors) {
        var chosen = new LinkedHashMap<String, BigDecimal>();
        for (var input : line.getLotsList()) {
            String lot = normalizeLot(input.getLot());
            BigDecimal quantity = parseQuantity(input.getQuantity(), field, errors);
            if (lot.isEmpty()) errors.reject(field, REQUIRED);
            else if (quantity == null || quantity.signum() == 0) errors.reject(field, "greaterThan(min=0)");
            else if (chosen.putIfAbsent(lot, quantity) != null) errors.reject(field, "repeated");
        }
        if (chosen.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add).compareTo(most) > 0) {
            errors.reject(field, "between(min=0|max=" + most.stripTrailingZeros().toPlainString() + ")");
        }
        return chosen.entrySet().stream().map(entry -> new LotQuantity(entry.getKey(), entry.getValue())).toList();
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public AdjustStockCommand toCommand(AdjustStockRequest request) {
        long companyId = companyId(request.getCompanyId());
        var errors = new ValidationErrors();
        UUID key = parseUuid(request.getIdempotencyKey());
        if (key == null) errors.reject("Idempotency-Key", "mustBeUuid");
        var reason = toDomain(StockAdjustmentReason.class, request.getReason(), "STOCK_ADJUSTMENT_REASON_", null, "reason", errors);
        if (reason == null && !errors.hasErrors()) errors.reject("reason", REQUIRED);
        UUID warehouseId = optionalUuid(request.getWarehouseId(), "warehouseId", errors);
        String notes = blankToNull(request.getNotes());
        if (notes != null && notes.length() > AdjustStockCommand.MAX_NOTES) {
            errors.reject("notes", "maxCharactersExceeded(max=" + AdjustStockCommand.MAX_NOTES + ")");
        }
        if (request.getLinesCount() == 0 || request.getLinesCount() > AdjustStockCommand.MAX_LINES) {
            errors.reject("lines", "itemsBetween(min=1|max=" + AdjustStockCommand.MAX_LINES + ")");
        }
        var lines = new ArrayList<AdjustStockCommand.Line>();
        var seen = new HashSet<LotOf>();
        for (int i = 0; i < request.getLinesCount(); i++) {
            var line = request.getLines(i);
            String path = "lines[" + i + "].";
            UUID productId = parseUuid(line.getProductId());
            String lot = normalizeLot(line.getLot());
            String repeatable = path + (lot.isEmpty() ? "productId" : "lot");
            LocalDate expiresOn = parseDate(line.getExpiresOn(), path + "expiresOn", errors);
            if (productId == null) errors.reject(path + "productId", "mustBeUuid");
            else if (!seen.add(new LotOf(productId, lot))) errors.reject(repeatable, "repeated");
            maxLength(path + "lot", lot, LotQuantity.MAX_LOT, errors);
            if (expiresOn != null && lot.isEmpty()) errors.reject(path + "lot", REQUIRED);
            lines.add(new AdjustStockCommand.Line(productId, lot, expiresOn,
                requiredStock(line.getExpectedStock(), path + "expectedStock", errors),
                requiredQuantity(line.getCountedStock(), path + "countedStock", errors)));
        }
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return new AdjustStockCommand(companyId, warehouseId, key, reason, notes, lines);
    }

    private record LotOf(UUID productId, String lot) {}

    /** The same lot is written in uppercase or lowercase, depending on who reads the label. */
    static String normalizeLot(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }

    public StockAdjustmentResponse toResponse(StockAdjustment adjustment) {
        return StockAdjustmentResponse.newBuilder().setId(adjustment.id().toString()).setNumber(adjustment.number())
            .setCountedProducts(adjustment.counted()).setChangedProducts(adjustment.changed())
            .setCreatedAt(toTimestamp(adjustment.createdAt())).build();
    }

    public UUID toReservationId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "reservationId: mustBeUuid");
        }
        return id;
    }

    public ReserveStockResponse toResponse(List<com.sanigest.catalog.inventory.dtos.view.StockShortage> shortages) {
        var response = ReserveStockResponse.newBuilder();
        shortages.forEach(stockShortage -> response.addShortages(StockShortage.newBuilder()
            .setProductId(stockShortage.productId().toString())
            .setAvailable(stockShortage.available().stripTrailingZeros().toPlainString())
            .setLot(stockShortage.lot() == null ? "" : stockShortage.lot())
            .setExpired(stockShortage.expired())));
        return response.build();
    }

    public ListStockMovementsResponse toMovementsResponse(PageResult<StockMovement> page) {
        return ListStockMovementsResponse.newBuilder()
            .addAllMovements(page.items().stream().map(InventoryGrpcMapper::toMovement).toList())
            .setPage(pageInfo(page))
            .build();
    }

    private static com.sanigest.contract.catalog.v1.StockMovement toMovement(StockMovement stockMovement) {
        return com.sanigest.contract.catalog.v1.StockMovement.newBuilder()
            .setId(Long.toString(stockMovement.id()))
            .setKind(StockMovementKind.valueOf("STOCK_MOVEMENT_KIND_" + stockMovement.kind().name()))
            .setQuantity(formatQuantity(stockMovement.quantity()))
            .setStockAfter(formatQuantity(stockMovement.stockAfter()))
            .setDocumentId(stockMovement.documentId() == null ? "" : stockMovement.documentId().toString())
            .setDocumentNumber(orEmpty(stockMovement.documentNumber()))
            .setOccurredAt(toTimestamp(stockMovement.occurredAt()))
            .setAdjustmentReason(com.sanigest.contract.catalog.v1.StockAdjustmentReason.valueOf(
                "STOCK_ADJUSTMENT_REASON_" + nameOrUnspecified(stockMovement.reason())))
            .setNotes(orEmpty(stockMovement.notes()))
            .setWarehouseId(stockMovement.warehouseId().toString())
            .setMissing(stockMovement.missing() == null ? "" : formatQuantity(stockMovement.missing()))
            .addAllLots(stockMovement.lots().stream().map(InventoryGrpcMapper::movementLot).toList())
            .build();
    }

    private static StockMovementLot movementLot(MovedLot lot) {
        return StockMovementLot.newBuilder().setLot(lot.lot()).setExpiresOn(isoDate(lot.expiresOn()))
            .setQuantity(formatQuantity(lot.quantity())).build();
    }

    private static String isoDate(LocalDate date) {
        return date == null ? "" : date.toString();
    }

    // === Kardex and revaluations ===

    public KardexQuery toQuery(GetKardexRequest request) {
        var errors = new ValidationErrors();
        UUID productId = productId(request.getProductId());
        LocalDate from = parseDate(request.getFrom(), "from", errors);
        LocalDate to = parseDate(request.getTo(), "to", errors);
        if (from != null && to != null && from.isAfter(to)) errors.reject("from", "fromAfterTo");
        var query = new KardexQuery(request.getCompanyId(), productId,
            optionalUuid(request.getWarehouseId(), "warehouseId", errors), from, to,
            toDomain(com.sanigest.catalog.inventory.enums.type.StockMovementKind.class, request.getKind(), "STOCK_MOVEMENT_KIND_",
                null, "kind", errors),
            request.getPage(), request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        errors.validate(validator, query);
        throwIfAny(errors);
        return query;
    }

    /** The language of whoever exports. */
    public String toLanguage(ExportKardexRequest request) {
        if (!Languages.SUPPORTED.contains(request.getLanguage())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT,
                "language: valueNotAllowedList(values=" + String.join(", ", Languages.SUPPORTED) + ")");
        }
        return request.getLanguage();
    }

    public GetKardexResponse toResponse(Kardex kardex) {
        return GetKardexResponse.newBuilder()
            .addAllEntries(kardex.page().items().stream().map(InventoryGrpcMapper::toEntry).toList())
            .setPage(pageInfo(kardex.page())).setOpening(toBalance(kardex.opening()))
            .setClosing(toBalance(kardex.closing()))
            .build();
    }

    public KardexExport toExport(Kardex kardex, String language) {
        return KardexExport.newBuilder().setContent(ByteString.copyFrom(KardexCsv.of(kardex, language))).build();
    }

    private static KardexEntry toEntry(Kardex.Entry kardexEntry) {
        var document = kardexEntry.document();
        return KardexEntry.newBuilder().setId(Long.toString(kardexEntry.id())).setDate(kardexEntry.date().toString())
            .setKind(StockMovementKind.valueOf("STOCK_MOVEMENT_KIND_" + kardexEntry.kind().name()))
            .setDocumentId(document.id() == null ? "" : document.id().toString()).setDocumentNumber(orEmpty(document.number()))
            .setPartId(document.partId() == null ? "" : document.partId().toString()).setPartNumber(orEmpty(document.partNumber()))
            .setWarehouseId(kardexEntry.warehouseId().toString())
            .setQuantity(formatQuantity(kardexEntry.quantity())).setMissing(formatQuantity(kardexEntry.missing()))
            .setUnitCost(unitCost(kardexEntry.unitCost())).setValue(formatAmount(kardexEntry.value()))
            .setCostDifference(formatAmount(kardexEntry.costDifference()))
            .setBalance(toBalance(kardexEntry.balance())).setNotes(orEmpty(kardexEntry.notes())).build();
    }

    private static KardexBalance toBalance(Kardex.Balance balance) {
        return KardexBalance.newBuilder().setQuantity(formatQuantity(balance.quantity()))
            .setValue(formatAmount(balance.value())).build();
    }

    public RevalueStockCommand toCommand(RevalueStockRequest request) {
        long companyId = companyId(request.getCompanyId());
        var errors = new ValidationErrors();
        UUID key = parseUuid(request.getIdempotencyKey());
        if (key == null) errors.reject("Idempotency-Key", "mustBeUuid");
        UUID productId = parseUuid(request.getProductId());
        if (productId == null) errors.reject("productId", "mustBeUuid");
        BigDecimal unitCost = parseMoney(request.getUnitCost(), "unitCost", errors);
        String reason = blankToNull(request.getReason());
        if (reason == null) errors.reject("reason", REQUIRED);
        maxLength("reason", reason, RevalueStockCommand.MAX_REASON, errors);
        throwIfAny(errors);
        return new RevalueStockCommand(companyId, key, productId, unitCost, reason);
    }

    public StockRevaluationResponse toResponse(StockRevaluation stockRevaluation) {
        return StockRevaluationResponse.newBuilder().setId(stockRevaluation.id().toString())
            .setNumber(stockRevaluation.number())
            .setProductId(stockRevaluation.productId().toString())
            .setPreviousUnitCost(unitCost(stockRevaluation.previousUnitCost()))
            .setUnitCost(unitCost(stockRevaluation.unitCost()))
            .setPreviousValue(formatAmount(stockRevaluation.previousValue()))
            .setValue(formatAmount(stockRevaluation.value()))
            .setCreatedAt(toTimestamp(stockRevaluation.createdAt())).build();
    }

    // === Warehouses and stock by warehouse ===

    public SaveWarehouseCommand toCommand(CreateWarehouseRequest request) {
        var errors = new ValidationErrors();
        var values = toWarehouseCommand(request.getCompanyId(), request.getCode(), request.getName(),
            request.getAddress(), true,
            false, errors);
        if (values.name() == null) errors.reject("name", REQUIRED);
        throwIfAny(errors);
        return values;
    }

    public SaveWarehouseCommand toCommand(UpdateWarehouseRequest request) {
        var errors = new ValidationErrors();
        var values = toWarehouseCommand(request.getCompanyId(), request.getCode(), request.getName(),
            request.getAddress(),
            request.getActive(), request.getIsDefault(), errors);
        throwIfAny(errors);
        return values;
    }

    private static SaveWarehouseCommand toWarehouseCommand(long companyId, String code, String name, String address,
        boolean active,
            boolean isDefault, ValidationErrors errors) {
        var values = new SaveWarehouseCommand(companyId(companyId), code.strip(), blankToNull(name), blankToNull(address),
            active, isDefault);
        if (values.code().isEmpty()) errors.reject("code", REQUIRED);
        else if (values.code().length() > SaveWarehouseCommand.MAX_CODE) {
            errors.reject("code", tooLong(SaveWarehouseCommand.MAX_CODE));
        } else if (!CODE.matcher(values.code()).matches()) {
            errors.reject("code", "invalidSku");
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
            throw new ServiceException(ErrorCode.NOT_FOUND, WarehouseErrors.NOT_FOUND);
        }
        return id;
    }

    public com.sanigest.contract.catalog.v1.Warehouse toResponse(Warehouse warehouse) {
        return com.sanigest.contract.catalog.v1.Warehouse.newBuilder().setId(warehouse.id().toString())
            .setCompanyId(warehouse.companyId())
            .setCode(warehouse.code()).setName(orEmpty(warehouse.name())).setAddress(orEmpty(warehouse.address()))
            .setActive(warehouse.active())
            .setIsDefault(warehouse.isDefault()).setVersion(warehouse.version()).build();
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
            parseQuantity(request.getMaxStock(), "maxStock", errors), blankToNull(request.getLocation()));
        if (settings.minStock() != null && settings.maxStock() != null
                && settings.maxStock().compareTo(settings.minStock()) < 0) {
            errors.reject("maxStock", "maxBelowMin");
        }
        maxLength("location", settings.location(), 150, errors);
        throwIfAny(errors);
        return settings;
    }

    public com.sanigest.contract.catalog.v1.StockLevel toResponse(StockLevel level) {
        return com.sanigest.contract.catalog.v1.StockLevel.newBuilder()
            .setProductId(level.productId().toString()).setProductName(level.productName()).setSku(level.sku())
            .setUnit(ProductUnit.valueOf("PRODUCT_UNIT_" + level.unit().name()))
            .setTracking(com.sanigest.contract.catalog.v1.ProductTracking.valueOf("PRODUCT_TRACKING_" + level.tracking().name()))
            .setWarehouseId(level.warehouseId().toString())
            .setOnHand(formatQuantity(level.onHand())).setReserved(formatQuantity(level.reserved()))
            .setExpired(formatQuantity(level.expired()))
            .setAvailable(formatQuantity(level.available())).setMinStock(formatQuantity(level.minStock()))
            .setMaxStock(formatQuantity(level.maxStock())).setLocation(orEmpty(level.location()))
            .setStockStatus(com.sanigest.contract.catalog.v1.StockStatus.valueOf("STOCK_STATUS_" + level.status().name()))
            .setVersion(level.version()).build();
    }

    public ListStockLevelsResponse toLevelsResponse(PageResult<StockLevel> page) {
        return ListStockLevelsResponse.newBuilder().addAllLevels(page.items().stream().map(this::toResponse).toList())
            .setPage(pageInfo(page)).build();
    }

    public List<String> toSerials(List<String> values) {
        var errors = new ValidationErrors();
        var serials = SerialNumbers.parse(values, "serials", errors);
        throwIfAny(errors);
        return serials;
    }

    public FindStockedSerialsResponse toStockedResponse(Map<String, Optional<UUID>> stocked) {
        var response = FindStockedSerialsResponse.newBuilder();
        stocked.forEach((serial, warehouseId) -> response.addSerials(StockedSerial.newBuilder().setSerial(serial)
            .setWarehouseId(warehouseId.map(UUID::toString).orElse(""))));
        return response.build();
    }

    public StockSerialQuery toQuery(ListStockSerialsRequest request) {
        var errors = new ValidationErrors();
        var query = new StockSerialQuery(request.getCompanyId(), optionalUuid(request.getWarehouseId(), "warehouseId", errors),
            optionalUuid(request.getProductId(), "productId", errors),
            toDomain(com.sanigest.catalog.inventory.enums.status.SerialStatus.class, request.getStatus(), "SERIAL_STATUS_", null, "status", errors),
            request.getQuery().strip(), request.getPage(), request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        errors.validate(validator, query);
        throwIfAny(errors);
        return query;
    }

    public ListStockSerialsResponse toSerialsResponse(PageResult<StockSerial> page) {
        return ListStockSerialsResponse.newBuilder()
            .addAllSerials(page.items().stream().map(InventoryGrpcMapper::toSerial).toList()).setPage(pageInfo(page))
            .build();
    }

    private static com.sanigest.contract.catalog.v1.StockSerial toSerial(StockSerial stockSerial) {
        var serial = com.sanigest.contract.catalog.v1.StockSerial.newBuilder()
            .setProductId(stockSerial.productId().toString())
            .setProductName(stockSerial.productName()).setSku(stockSerial.sku()).setSerial(stockSerial.serial())
            .setStatus(SerialStatus.valueOf("SERIAL_STATUS_" + stockSerial.status().name()))
            .setWarehouseId(stockSerial.warehouseId() == null ? "" : stockSerial.warehouseId().toString())
            .setCustomerId(stockSerial.customerId() == null ? "" : stockSerial.customerId().toString())
            .setWarrantyUntil(isoDate(stockSerial.warrantyUntil()));
        if (stockSerial.purchase() != null) serial.setPurchaseId(stockSerial.purchase().id().toString())
            .setPurchaseNumber(orEmpty(stockSerial.purchase().number()));
        if (stockSerial.sale() != null) serial.setSaleId(stockSerial.sale().id().toString())
            .setSaleNumber(orEmpty(stockSerial.sale().number()));
        return serial.build();
    }

    public StockLotQuery toQuery(ListStockLotsRequest request) {
        var errors = new ValidationErrors();
        var query = new StockLotQuery(request.getCompanyId(), optionalUuid(request.getWarehouseId(), "warehouseId", errors),
            optionalUuid(request.getProductId(), "productId", errors), request.getQuery().strip(),
            parseDate(request.getExpiresUntil(), "expiresUntil", errors), request.getPage(),
            request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        errors.validate(validator, query);
        throwIfAny(errors);
        return query;
    }

    public ListStockLotsResponse toLotsResponse(PageResult<StockLot> page) {
        return ListStockLotsResponse.newBuilder()
            .addAllLots(page.items().stream().map(InventoryGrpcMapper::toLot).toList())
            .setPage(pageInfo(page)).build();
    }

    private static com.sanigest.contract.catalog.v1.StockLot toLot(StockLot lot) {
        var stock = lot.stock();
        return com.sanigest.contract.catalog.v1.StockLot.newBuilder()
            .setProductId(lot.productId().toString()).setProductName(lot.productName()).setSku(lot.sku())
            .setUnit(ProductUnit.valueOf("PRODUCT_UNIT_" + lot.unit().name())).setWarehouseId(lot.warehouseId().toString())
            .setLot(stock.lot()).setExpiresOn(isoDate(stock.expiresOn())).setOnHand(formatQuantity(stock.onHand()))
            .setReserved(formatQuantity(stock.reserved())).setAvailable(formatQuantity(lot.available()))
            .setExpired(lot.expired()).build();
    }

    private static PageInfo pageInfo(PageResult<?> page) {
        return PageInfo.newBuilder().setPage(page.page()).setSize(page.size()).setTotalElements(page.totalElements())
            .setTotalPages(page.totalPages()).build();
    }

    private static UUID optionalUuid(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        UUID id = parseUuid(value);
        if (id == null) errors.reject(field, "mustBeUuid");
        return id;
    }

    private static void maxLength(String field, String value, int max, ValidationErrors errors) {
        if (value != null && value.length() > max) errors.reject(field, tooLong(max));
    }

    private static String tooLong(int max) {
        return "maxCharactersExceeded(max=" + max + ")";
    }

    private static void throwIfAny(ValidationErrors errors) {
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }
}
