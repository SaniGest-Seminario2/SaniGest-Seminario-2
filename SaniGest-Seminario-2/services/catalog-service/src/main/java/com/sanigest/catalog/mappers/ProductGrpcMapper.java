package com.sanigest.catalog.mappers;

import static com.sanigest.catalog.utils.Texts.blankToNull;

import com.sanigest.catalog.dtos.StockReservation;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockResponse;
import com.sanigest.contract.catalog.v1.StockShortage;
import com.sanigest.errors.CommonErrors;
import java.util.LinkedHashMap;
import java.util.Map;
import com.google.protobuf.Timestamp;
import com.sanigest.catalog.client.SupplierClient;
import com.sanigest.catalog.dtos.AdjustStockCommand;
import com.sanigest.catalog.dtos.CreateProductCommand;
import com.sanigest.catalog.dtos.ImportResult;
import com.sanigest.catalog.dtos.PageResult;
import com.sanigest.catalog.dtos.ProductDetail;
import com.sanigest.catalog.dtos.ProductQuery;
import com.sanigest.catalog.dtos.ProductSummary;
import com.sanigest.catalog.dtos.StockAdjustment;
import com.sanigest.catalog.dtos.StockMovement;
import com.sanigest.catalog.dtos.StockMovementQuery;
import com.sanigest.catalog.dtos.UpdateProductCommand;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.enums.ProductCategory;
import com.sanigest.catalog.enums.ProductSort;
import com.sanigest.catalog.enums.ProductStatus;
import com.sanigest.catalog.enums.ProductType;
import com.sanigest.catalog.enums.ProductUnit;
import com.sanigest.catalog.enums.StockAdjustmentReason;
import com.sanigest.catalog.enums.StockStatus;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.policy.ProductPricing;
import com.sanigest.catalog.service.ProductService;
import com.sanigest.contract.catalog.v1.AdjustStockRequest;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.ImportProductsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsResponse;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ListProductsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsRequest;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ProductListItem;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductSummaryResponse;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Translates between the gRPC contract and the domain. It validates the <b>form</b> (Bean Validation, enums and
 * decimals). An {@code UNSPECIFIED} enum is "no value" (in the category, "no category"); an unknown one is a
 * validation error.
 */
@Component
public class ProductGrpcMapper {

    /** Up to 13 integer digits, what {@code NUMERIC(15,2)} accepts. */
    private static final Pattern MONEY = Pattern.compile("\\d{1,13}(\\.\\d{1,2})?");
    private static final int QUANTITY_DECIMALS = 4;
    /** Up to 12 integer digits, what {@code NUMERIC(16,4)} accepts. The decimals are checked separately. */
    private static final Pattern QUANTITY = Pattern.compile("\\d{1,12}(\\.\\d{1,20})?");

    static final String REQUIRED = "Es obligatorio";
    static final String INVALID_MONEY = "Debe ser un monto válido, mayor o igual que 0, con 2 decimales";
    static final String INVALID_QUANTITY = "Debe ser una cantidad válida, mayor o igual que 0";
    static final String TOO_MANY_DECIMALS = "Debe tener como máximo " + QUANTITY_DECIMALS + " decimales";

    private final Validator validator;

    public ProductGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public CreateProductCommand toCommand(CreateProductRequest request) {
        return toCommand(request, new ValidationErrors());
    }

    /**
     * Same fields and validations as creation, except the initial stock, which is not edited.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}; NOT_FOUND if the id is not a
     * UUID
     */
    public UpdateProductCommand toCommand(UpdateProductRequest request) {
        UUID productId = toProductId(request.getProductId());
        var errors = new ValidationErrors();
        if (!request.getProduct().getInitialStock().isBlank()) {
            errors.reject("initialStock", "campo no permitido");
        }
        return new UpdateProductCommand(productId, request.getVersion(), toCommand(request.getProduct(), errors));
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code rows[i].campo: mensaje; ...} */
    public List<CreateProductCommand> toCommands(ImportProductsRequest request) {
        if (request.getCompanyId() <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
        return ImportRows.map(request.getRowsList(),
            row -> toCommand(row.toBuilder().setCompanyId(request.getCompanyId()).build()));
    }

    public ImportProductsResponse toResponse(ImportResult result) {
        return ImportProductsResponse.newBuilder().setNewCount(result.newCount())
            .addAllExistingRows(result.existing()).build();
    }

    private CreateProductCommand toCommand(CreateProductRequest request, ValidationErrors errors) {
        var command = new CreateProductCommand(
            request.getCompanyId(),
            toDomain(ProductType.class, request.getType(), "PRODUCT_TYPE_", null, "type", errors),
            blankToNull(request.getName()),
            blankToNull(request.getSku()),
            toDomain(ProductCategory.class, request.getCategory(), "PRODUCT_CATEGORY_", null, "category", errors),
            blankToNull(request.getBarcode()),
            toDomain(ProductUnit.class, request.getUnit(), "PRODUCT_UNIT_", null, "unit", errors),
            blankToNull(request.getDescription()),
            money(request.getCost(), "cost", errors),
            money(request.getPrice(), "price", errors),
            taxRate(request.getTaxRate(), errors),
            request.getTaxExempt(),
            request.getTrackInventory(),
            quantity(request.getInitialStock(), "initialStock", errors),
            quantity(request.getMinStock(), "minStock", errors),
            quantity(request.getMaxStock(), "maxStock", errors),
            blankToNull(request.getLocation()),
            supplierId(request.getMainSupplierId(), errors),
            toDomain(ProductStatus.class, request.getStatus(), "PRODUCT_STATUS_", null, "status", errors),
            request.getAvailableForSale(),
            request.getAvailableForPurchase());
        validate(command, errors);
        return command;
    }

    /** An id that is not a UUID does not identify any item: NOT_FOUND, like any other nonexistent one. */
    public UUID toProductId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductService.NOT_FOUND);
        }
        return id;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public ProductQuery toQuery(ListProductsRequest request) {
        var errors = new ValidationErrors();
        var query = new ProductQuery(
            request.getCompanyId(),
            request.getPage(),
            request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize(),
            request.getQuery().strip(),
            request.getCode().strip(),
            toDomain(ProductType.class, request.getType(), "PRODUCT_TYPE_", null, "type", errors),
            toDomain(StockStatus.class, request.getStockStatus(), "STOCK_STATUS_", null, "stockStatus", errors),
            toDomain(ProductStatus.class, request.getStatus(), "PRODUCT_STATUS_", null, "status", errors),
            toDomain(ProductSort.class, request.getSort(), "PRODUCT_SORT_", ProductSort.NAME_ASC, "sort", errors));
        validate(query, errors);
        return query;
    }

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public StockMovementQuery toQuery(ListStockMovementsRequest request) {
        var query = new StockMovementQuery(request.getCompanyId(), toProductId(request.getProductId()), request.getPage(),
            request.getSize() == 0 ? ProductQuery.DEFAULT_SIZE : request.getSize());
        validate(query, new ValidationErrors());
        return query;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public StockReservation toReservation(ReserveStockRequest request) {
        if (request.getCompanyId() <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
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
        return new StockReservation(request.getCompanyId(), id, quantities);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public AdjustStockCommand toCommand(AdjustStockRequest request) {
        if (request.getCompanyId() <= 0) {
            throw CommonErrors.invalidCompanyId();
        }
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
        return new AdjustStockCommand(request.getCompanyId(), key, reason, notes, lines);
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
            .addAllMovements(page.items().stream().map(ProductGrpcMapper::movement).toList())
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

    /** @param costVisible without {@code PRODUCTS_COST_READ} the cost is empty */
    public ProductListItem toListItem(Product product, boolean costVisible) {
        return ProductListItem.newBuilder()
            .setId(product.getId().toString())
            .setSku(product.getSku())
            .setName(product.getName())
            .setType(type(product))
            .setCategory(category(product))
            .setCost(costVisible ? product.getCost().toPlainString() : "")
            .setPrice(product.getPrice().toPlainString())
            .setMinStock(quantity(product.getMinStock()))
            .setCurrentStock(quantity(product.getCurrentStock()))
            .setStockStatus(stockStatus(product))
            .setStatus(status(product))
            .build();
    }

    public ListProductsResponse toListResponse(PageResult<ProductListItem> page) {
        return ListProductsResponse.newBuilder()
            .addAllProducts(page.items())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    public ProductSummaryResponse toResponse(ProductSummary summary) {
        return ProductSummaryResponse.newBuilder()
            .setTotal(summary.total())
            .setProducts(summary.products())
            .setServices(summary.services())
            .setLowOrOutOfStock(summary.lowOrOutOfStock())
            .build();
    }

    public ProductResponse toResponse(ProductDetail detail) {
        var product = detail.product();
        BigDecimal stock = product.getCurrentStock();
        var builder = ProductResponse.newBuilder()
            .setId(product.getId().toString())
            .setCompanyId(product.getCompanyId())
            .setType(type(product))
            .setName(product.getName())
            .setSku(product.getSku())
            .setCategory(category(product))
            .setBarcode(orEmpty(product.getBarcode()))
            .setUnit(com.sanigest.contract.catalog.v1.ProductUnit.valueOf("PRODUCT_UNIT_" + product.getUnit().name()))
            .setDescription(orEmpty(product.getDescription()))
            .setPrice(product.getPrice().toPlainString())
            .setTaxRate(product.getTaxRate().toPlainString())
            .setTaxExempt(product.isTaxExempt())
            .setTrackInventory(product.isTrackInventory())
            .setMinStock(quantity(product.getMinStock()))
            .setMaxStock(quantity(product.getMaxStock()))
            .setLocation(orEmpty(product.getLocation()))
            .setMainSupplierId(product.getMainSupplierId() == null ? "" : product.getMainSupplierId().toString())
            .setMainSupplierName(orEmpty(detail.mainSupplierName()))
            .setStatus(status(product))
            .setAvailableForSale(product.isAvailableForSale())
            .setAvailableForPurchase(product.isAvailableForPurchase())
            .setFinalPrice(ProductPricing.finalPrice(product.getPrice(), product.getTaxRate()).toPlainString())
            .setCurrentStock(quantity(stock))
            .setStockStatus(stockStatus(product))
            .setCreatedBy(product.getCreatedBy().toString())
            .setVersion(product.getVersion());
        // The profit, the margin and the stock value reveal the cost: they go together or none does.
        if (detail.costVisible()) {
            BigDecimal margin = ProductPricing.grossMargin(product.getPrice(), product.getCost());
            builder.setCost(product.getCost().toPlainString())
                .setGrossProfit(ProductPricing.grossProfit(product.getPrice(), product.getCost()).toPlainString())
                .setGrossMargin(margin == null ? "" : margin.toPlainString())
                .setStockValue(stock == null ? "" : ProductPricing.stockValue(stock, product.getCost()).toPlainString());
        }
        if (product.getCreatedAt() != null) builder.setCreatedAt(timestamp(product.getCreatedAt()));
        if (product.getUpdatedAt() != null) builder.setUpdatedAt(timestamp(product.getUpdatedAt()));
        return builder.build();
    }

    private void validate(Object value, ValidationErrors errors) {
        errors.validate(validator, value);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    /** Required, with scale 2: the same one the database returns. */
    private static BigDecimal money(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) {
            errors.reject(field, REQUIRED);
            return null;
        }
        if (!MONEY.matcher(value.strip()).matches()) {
            errors.reject(field, INVALID_MONEY);
            return null;
        }
        return new BigDecimal(value.strip()).setScale(2);
    }

    private static BigDecimal taxRate(String value, ValidationErrors errors) {
        if (value.isBlank()) {
            errors.reject("taxRate", REQUIRED);
            return null;
        }
        if (!ProductPolicy.TAX_RATES.contains(value.strip())) {
            errors.reject("taxRate", "Valor no permitido. Valores: " + String.join(", ", ProductPolicy.TAX_RATES));
            return null;
        }
        return new BigDecimal(value.strip());
    }

    /** Optional. Trailing zeros do not count as decimals: {@code 2.50000} is valid. */
    private static BigDecimal quantity(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        if (!QUANTITY.matcher(value.strip()).matches()) {
            errors.reject(field, INVALID_QUANTITY);
            return null;
        }
        var parsed = new BigDecimal(value.strip()).stripTrailingZeros();
        if (parsed.scale() > QUANTITY_DECIMALS) {
            errors.reject(field, TOO_MANY_DECIMALS);
            return null;
        }
        return parsed;
    }

    private static BigDecimal requiredQuantity(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) errors.reject(field, REQUIRED);
        return quantity(value, field, errors);
    }

    private static UUID supplierId(String value, ValidationErrors errors) {
        if (value.isBlank()) return null;
        UUID id = parseUuid(value.strip());
        if (id == null) errors.reject("mainSupplierId", SupplierClient.NOT_FOUND);
        return id;
    }

    /** {@code UUID.fromString} accepts abbreviated forms; the canonical 36-character form is required. */
    private static UUID parseUuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equals(value.toLowerCase(Locale.ROOT)) ? id : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static com.sanigest.contract.catalog.v1.ProductType type(Product product) {
        return com.sanigest.contract.catalog.v1.ProductType.valueOf("PRODUCT_TYPE_" + product.getType().name());
    }

    private static com.sanigest.contract.catalog.v1.ProductStatus status(Product product) {
        return com.sanigest.contract.catalog.v1.ProductStatus.valueOf("PRODUCT_STATUS_" + product.getStatus().name());
    }

    private static com.sanigest.contract.catalog.v1.ProductCategory category(Product product) {
        return com.sanigest.contract.catalog.v1.ProductCategory.valueOf(
            "PRODUCT_CATEGORY_" + nameOrUnspecified(product.getCategory()));
    }

    private static com.sanigest.contract.catalog.v1.StockStatus stockStatus(Product product) {
        return com.sanigest.contract.catalog.v1.StockStatus.valueOf(
            "STOCK_STATUS_" + nameOrUnspecified(product.getStockStatus()));
    }

    private static String nameOrUnspecified(Enum<?> value) {
        return value == null ? "UNSPECIFIED" : value.name();
    }

    /** The contract's enums are prefixed ({@code PRODUCT_TYPE_SERVICE}); the domain's are not. */
    private static <E extends Enum<E>> E toDomain(Class<E> type, Enum<?> proto, String prefix, E fallback,
            String field, ValidationErrors errors) {
        String name = proto.name();
        if (name.equals(prefix + "UNSPECIFIED")) return fallback;
        String value = name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        return errors.parseEnum(type, value, field);
    }

    /** Without trailing zeros or scientific notation: {@code 120}, {@code 2.5}. */
    private static String quantity(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
