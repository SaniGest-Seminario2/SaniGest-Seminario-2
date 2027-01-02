package com.sanigest.catalog.mappers;

import static com.sanigest.catalog.mappers.ContractValues.REQUIRED;
import static com.sanigest.catalog.mappers.ContractValues.nameOrUnspecified;
import static com.sanigest.catalog.mappers.ContractValues.parseFactor;
import static com.sanigest.catalog.mappers.ContractValues.parseMoney;
import static com.sanigest.catalog.mappers.ContractValues.orEmpty;
import static com.sanigest.catalog.mappers.ContractValues.parseUuid;
import static com.sanigest.catalog.mappers.ContractValues.formatQuantity;
import static com.sanigest.catalog.mappers.ContractValues.parseQuantity;
import static com.sanigest.catalog.mappers.ContractValues.toTimestamp;
import static com.sanigest.catalog.mappers.ContractValues.toDomain;
import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

import com.sanigest.catalog.dtos.command.CreateProductCommand;
import com.sanigest.catalog.dtos.command.CreateVariantsCommand;
import com.sanigest.catalog.dtos.command.NewVariant;
import com.sanigest.catalog.dtos.command.UpdateProductCommand;
import com.sanigest.catalog.dtos.query.ProductQuery;
import com.sanigest.catalog.dtos.result.ImportResult;
import com.sanigest.catalog.dtos.summary.ProductSummary;
import com.sanigest.catalog.dtos.view.ProductAttribute;
import com.sanigest.catalog.dtos.view.ProductDetail;
import com.sanigest.catalog.dtos.view.ProductListRow;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.filter.VariantFilter;
import com.sanigest.catalog.enums.sort.ProductSort;
import com.sanigest.catalog.enums.status.ProductStatus;
import com.sanigest.catalog.enums.status.StockStatus;
import com.sanigest.catalog.enums.type.ProductTracking;
import com.sanigest.catalog.enums.type.ProductType;
import com.sanigest.catalog.enums.type.ProductUnit;
import com.sanigest.catalog.exceptions.BrandErrors;
import com.sanigest.catalog.exceptions.CategoryErrors;
import com.sanigest.catalog.exceptions.ProductErrors;
import com.sanigest.catalog.exceptions.SupplierErrors;
import com.sanigest.catalog.policy.ProductPolicy;
import com.sanigest.catalog.utils.calculator.ProductPricing;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.CreateProductVariantsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsRequest;
import com.sanigest.contract.catalog.v1.ImportProductsResponse;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ListProductsResponse;
import com.sanigest.contract.catalog.v1.PageInfo;
import com.sanigest.contract.catalog.v1.ProductListItem;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductSummaryResponse;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Translates between the gRPC contract and the domain. It validates the <b>form</b> (Bean Validation, enums and
 * decimals). An {@code UNSPECIFIED} enum is "no value"; an unknown one is a
 * validation error.
 */
@Component
public class ProductGrpcMapper {

    /** Up to 13 integer digits, what {@code NUMERIC(15,2)} accepts. */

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
            errors.reject("initialStock", "fieldNotAllowed");
        }
        if (!request.getProduct().getWarehouseId().isBlank()) {
            errors.reject("warehouseId", "fieldNotAllowed");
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
            optionalUuid(request.getCategoryId(), "categoryId", CategoryErrors.NOT_FOUND, errors),
            optionalUuid(request.getBrandId(), "brandId", BrandErrors.NOT_FOUND, errors),
            blankToNull(request.getBarcode()),
            toDomain(ProductUnit.class, request.getUnit(), "PRODUCT_UNIT_", null, "unit", errors),
            blankToNull(request.getDescription()),
            parseMoney(request.getCost(), "cost", errors),
            parseMoney(request.getPrice(), "price", errors),
            taxRate(request.getTaxRate(), errors),
            request.getTaxExempt(),
            request.getTrackInventory(),
            toDomain(ProductTracking.class, request.getTracking(), "PRODUCT_TRACKING_", null, "tracking", errors),
            parseQuantity(request.getInitialStock(), "initialStock", errors),
            parseQuantity(request.getMinStock(), "minStock", errors),
            parseQuantity(request.getMaxStock(), "maxStock", errors),
            blankToNull(request.getLocation()),
            optionalUuid(request.getMainSupplierId(), "mainSupplierId", SupplierErrors.NOT_FOUND, errors),
            toDomain(ProductStatus.class, request.getStatus(), "PRODUCT_STATUS_", null, "status", errors),
            request.getAvailableForSale(),
            request.getAvailableForPurchase(),
            optionalUuid(request.getWarehouseId(), "warehouseId", "warehouseNotFound", errors),
            request.hasWarrantyMonths() ? request.getWarrantyMonths() : null,
            toUnits(request, errors));
        validate(command, errors);
        return command;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}; NOT_FOUND if the id is not a UUID */
    public CreateVariantsCommand toCommand(CreateProductVariantsRequest request) {
        UUID parentId = toProductId(request.getProductId());
        var errors = new ValidationErrors();
        var variants = new ArrayList<NewVariant>();
        for (int i = 0; i < request.getVariantsCount(); i++) {
            var variant = request.getVariants(i);
            String field = "variants[" + i + "].";
            variants.add(new NewVariant(variant.getValuesList().stream().map(String::strip).toList(), blankToNull(variant.getSku()),
                blankToNull(variant.getBarcode()), optionalMoney(variant.getCost(), field + "cost", errors),
                optionalMoney(variant.getPrice(), field + "price", errors),
                parseQuantity(variant.getInitialStock(), field + "initialStock", errors)));
            checkLength(variant.getSku(), field + "sku", errors);
            checkLength(variant.getBarcode(), field + "barcode", errors);
        }
        var command = new CreateVariantsCommand(request.getCompanyId(), parentId, request.getVersion(),
            request.getAttributesList().stream().map(attribute -> new ProductAttribute(attribute.getName().strip(),
                attribute.getValuesList().stream().map(String::strip).toList())).toList(),
            variants, request.getTrackInventory(),
            toDomain(ProductTracking.class, request.getTracking(), "PRODUCT_TRACKING_", null, "tracking", errors),
            parseQuantity(request.getMinStock(), "minStock", errors));
        validate(command, errors);
        return command;
    }

    /** One without a unit or a factor has its error and is left out: {@code ProductPolicy} does not get to see it. */
    private static List<UnitConversion> toUnits(CreateProductRequest request, ValidationErrors errors) {
        var units = new ArrayList<UnitConversion>();
        for (int i = 0; i < request.getUnitsCount(); i++) {
            var other = request.getUnits(i);
            String field = "units[" + i + "].";
            var unit = toDomain(ProductUnit.class, other.getUnit(), "PRODUCT_UNIT_", null, field + "unit", errors);
            if (other.getUnit() == com.sanigest.contract.catalog.v1.ProductUnit.PRODUCT_UNIT_UNSPECIFIED) errors.reject(field + "unit", REQUIRED);
            var factor = parseFactor(other.getFactor(), field + "factor", errors);
            checkLength(other.getBarcode(), field + "barcode", errors);
            if (unit != null && factor != null) {
                units.add(new UnitConversion(request.getCompanyId(), unit, factor, blankToNull(other.getBarcode()), other.getForPurchase(), other.getForSale()));
            }
        }
        return units;
    }

    private static List<ProductUnitConversion> toUnits(Product product) {
        return product.getUnits().stream().map(other -> ProductUnitConversion.newBuilder().setUnit(toUnit(other.unit()))
            .setFactor(formatQuantity(other.factor())).setBarcode(orEmpty(other.barcode()))
            .setForPurchase(other.forPurchase()).setForSale(other.forSale()).build()).toList();
    }

    private static com.sanigest.contract.catalog.v1.ProductUnit toUnit(ProductUnit unit) {
        return com.sanigest.contract.catalog.v1.ProductUnit.valueOf("PRODUCT_UNIT_" + unit.name());
    }

    private static BigDecimal optionalMoney(String value, String field, ValidationErrors errors) {
        return value.isBlank() ? null : parseMoney(value, field, errors);
    }

    /** SKU and barcode have the same maximum. */
    private static void checkLength(String value, String field, ValidationErrors errors) {
        if (value.strip().length() > CreateProductCommand.MAX_SKU) {
            errors.reject(field, "maxCharacters(max=" + CreateProductCommand.MAX_SKU + ")");
        }
    }

    private static List<com.sanigest.contract.catalog.v1.ProductAttribute> toAttributes(Product product) {
        return product.getAttributes().stream().map(attribute -> com.sanigest.contract.catalog.v1.ProductAttribute.newBuilder()
            .setName(attribute.name()).addAllValues(attribute.values()).build()).toList();
    }

    /** An id that is not a UUID does not identify any item: NOT_FOUND, like any other nonexistent one. */
    public UUID toProductId(String value) {
        UUID id = parseUuid(value);
        if (id == null) {
            throw new ServiceException(ErrorCode.NOT_FOUND, ProductErrors.NOT_FOUND);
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
            toDomain(ProductSort.class, request.getSort(), "PRODUCT_SORT_", ProductSort.NAME_ASC, "sort", errors),
            request.getWithoutCost(),
            optionalUuid(request.getParentId(), "parentId", ProductErrors.NOT_FOUND, errors),
            toDomain(VariantFilter.class, request.getVariants(), "PRODUCT_VARIANT_FILTER_", VariantFilter.ALL, "variants", errors));
        validate(query, errors);
        return query;
    }

    /** Without {@code PRODUCTS_COST_READ} the cost is empty. */
    public ProductListItem toListItem(ProductListRow row) {
        var product = row.product();
        return ProductListItem.newBuilder()
            .setId(product.getId().toString())
            .setSku(product.getSku())
            .setName(product.getName())
            .setType(toType(product))
            .setCategoryId(toText(product.getCategoryId()))
            .setBrandId(toText(product.getBrandId()))
            .setParentId(toText(product.getParentId()))
            .setVariantCount(row.variantCount())
            .addAllAttributes(toAttributes(product))
            .setUnit(toUnit(product.getUnit()))
            .addAllUnits(toUnits(product))
            .setCost(row.costVisible() ? product.getCost().toPlainString() : "")
            .setPrice(product.getPrice().toPlainString())
            .setMinStock(formatQuantity(product.getMinStock()))
            .setCurrentStock(formatQuantity(product.getCurrentStock()))
            .setStockStatus(stockStatus(product))
            .setStatus(toStatus(product))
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
            .setType(toType(product))
            .setName(product.getName())
            .setSku(product.getSku())
            .setCategoryId(toText(product.getCategoryId()))
            .setBrandId(toText(product.getBrandId()))
            .setParentId(toText(product.getParentId()))
            .addAllAttributes(toAttributes(product))
            .setHasVariants(product.hasVariants())
            .setParentName(orEmpty(detail.parentName()))
            .setBarcode(orEmpty(product.getBarcode()))
            .setUnit(toUnit(product.getUnit()))
            .addAllUnits(toUnits(product))
            .setDescription(orEmpty(product.getDescription()))
            .setPrice(product.getPrice().toPlainString())
            .setTaxRate(product.getTaxRate().toPlainString())
            .setTaxExempt(product.isTaxExempt())
            .setTrackInventory(product.isTrackInventory())
            .setTracking(com.sanigest.contract.catalog.v1.ProductTracking.valueOf("PRODUCT_TRACKING_" + product.getTracking().name()))
            .setMinStock(formatQuantity(product.getMinStock()))
            .setMaxStock(formatQuantity(product.getMaxStock()))
            .setLocation(orEmpty(product.getLocation()))
            .setMainSupplierId(toText(product.getMainSupplierId()))
            .setMainSupplierName(orEmpty(detail.mainSupplierName()))
            .setStatus(toStatus(product))
            .setAvailableForSale(product.isAvailableForSale())
            .setAvailableForPurchase(product.isAvailableForPurchase())
            .setFinalPrice(ProductPricing.finalPrice(product.getPrice(), product.getTaxRate()).toPlainString())
            .setCurrentStock(formatQuantity(stock))
            .setInTransit(stock == null ? "" : formatQuantity(product.getInTransit()))
            .setStockStatus(stockStatus(product))
            .setCreatedBy(product.getCreatedBy().toString())
            .setVersion(product.getVersion());
        // The profit, the margin and the stock value reveal the cost: they go together or none does.
        if (detail.costVisible()) {
            BigDecimal margin = ProductPricing.grossMargin(product.getPrice(), product.getCost());
            builder.setCost(product.getCost().toPlainString())
                .setGrossProfit(ProductPricing.grossProfit(product.getPrice(), product.getCost()).toPlainString())
                .setGrossMargin(margin == null ? "" : margin.toPlainString())
                .setStockValue(stock == null ? "" : product.getInventoryValue().setScale(2).toPlainString());
        }
        if (product.getWarrantyMonths() != null) builder.setWarrantyMonths(product.getWarrantyMonths());
        if (product.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(product.getCreatedAt()));
        if (product.getUpdatedAt() != null) builder.setUpdatedAt(toTimestamp(product.getUpdatedAt()));
        return builder.build();
    }

    private void validate(Object value, ValidationErrors errors) {
        errors.validate(validator, value);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
    }

    /** Required, with scale 2: the same one the database returns. */
    private static BigDecimal taxRate(String value, ValidationErrors errors) {
        if (value.isBlank()) {
            errors.reject("taxRate", REQUIRED);
            return null;
        }
        if (!ProductPolicy.TAX_RATES.contains(value.strip())) {
            errors.reject("taxRate", "valueNotAllowedList(values=" + String.join(", ", ProductPolicy.TAX_RATES) + ")");
            return null;
        }
        return new BigDecimal(value.strip());
    }

    /** One that is not a UUID does not identify anything: {@code notFound}, like any other nonexistent one. */
    private static UUID optionalUuid(String value, String field, String notFound, ValidationErrors errors) {
        if (value.isBlank()) return null;
        UUID id = parseUuid(value.strip());
        if (id == null) errors.reject(field, notFound);
        return id;
    }

    private static String toText(UUID id) {
        return id == null ? "" : id.toString();
    }

    private static com.sanigest.contract.catalog.v1.ProductType toType(Product product) {
        return com.sanigest.contract.catalog.v1.ProductType.valueOf("PRODUCT_TYPE_" + product.getType().name());
    }

    private static com.sanigest.contract.catalog.v1.ProductStatus toStatus(Product product) {
        return com.sanigest.contract.catalog.v1.ProductStatus.valueOf("PRODUCT_STATUS_" + product.getStatus().name());
    }

    private static com.sanigest.contract.catalog.v1.StockStatus stockStatus(Product product) {
        return com.sanigest.contract.catalog.v1.StockStatus.valueOf(
            "STOCK_STATUS_" + nameOrUnspecified(product.getStockStatus()));
    }
}
