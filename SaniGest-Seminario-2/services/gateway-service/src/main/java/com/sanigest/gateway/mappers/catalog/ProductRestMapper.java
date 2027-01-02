package com.sanigest.gateway.mappers.catalog;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.catalog.v1.CategoryKind;
import com.sanigest.contract.catalog.v1.ListProductBrandsResponse;
import com.sanigest.contract.catalog.v1.ListProductCategoriesResponse;
import com.sanigest.contract.catalog.v1.ListProductsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ProductAttribute;
import com.sanigest.contract.catalog.v1.ProductBrandResponse;
import com.sanigest.contract.catalog.v1.ProductCategoryResponse;
import com.sanigest.contract.catalog.v1.ProductListItem;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductSort;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductSummaryResponse;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.ProductVariantFilter;
import com.sanigest.contract.catalog.v1.SerialStatus;
import com.sanigest.contract.catalog.v1.StockAdjustmentReason;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockMovement;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.gateway.dtos.catalog.ProductAttributeBody;
import com.sanigest.gateway.dtos.catalog.ProductBrandBody;
import com.sanigest.gateway.dtos.catalog.ProductCategoryBody;
import com.sanigest.gateway.dtos.catalog.ProductDetailBody;
import com.sanigest.gateway.dtos.catalog.ProductListItemBody;
import com.sanigest.gateway.dtos.catalog.ProductSummaryBody;
import com.sanigest.gateway.dtos.catalog.ProductUnitBody;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.inventory.StockAdjustmentBody;
import com.sanigest.gateway.dtos.inventory.StockMovementBody;
import com.sanigest.gateway.dtos.inventory.StockMovementLotBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.List;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of products and services. In REST enums have no prefix ({@code SERVICE}); in the contract,
 * they do ({@code PRODUCT_TYPE_SERVICE}). An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class ProductRestMapper {

    public static final String TYPES = "PRODUCT, SERVICE";
    public static final String CATEGORY_KINDS = "PRODUCT, SERVICE, BOTH";
    public static final String UNITS = "UNIT, BOX, PACKAGE, POUND, KILOGRAM, LITER, METER, SERVICE, HOUR, DAY, MONTH, "
        + "PROJECT";
    public static final String TRACKINGS = "NONE, LOT, SERIAL";
    public static final String STATUSES = "ACTIVE, INACTIVE";
    public static final String STOCK_STATUSES = "AVAILABLE, AT_MINIMUM, LOW, OUT_OF_STOCK";
    public static final String VARIANT_FILTERS = "SELLABLE, GROUPED";
    public static final String SERIAL_STATUSES = "IN_STOCK, SOLD, RETURNED_TO_SUPPLIER, LOST";
    public static final String ADJUSTMENT_REASONS = "COUNT, DAMAGE, LOSS, CORRECTION, EXPIRED";
    public static final String MOVEMENT_KINDS = "INITIAL, OPENING, PURCHASE, SALE, CUSTOMER_RETURN, SUPPLIER_RETURN, ADJUSTMENT, "
        + "REVALUATION, TRANSFER_OUT, TRANSFER_IN";
    public static final String SORTS = "name,asc, createdAt,desc";

    private static final String TYPE = "PRODUCT_TYPE_";
    private static final String CATEGORY_KIND = "CATEGORY_KIND_";
    private static final String UNIT = "PRODUCT_UNIT_";
    private static final String TRACKING = "PRODUCT_TRACKING_";
    private static final String STATUS = "PRODUCT_STATUS_";
    private static final String VARIANT_FILTER = "PRODUCT_VARIANT_FILTER_";
    private static final String STOCK_STATUS = "STOCK_STATUS_";
    private static final String SERIAL_STATUS = "SERIAL_STATUS_";
    private static final String MOVEMENT_KIND = "STOCK_MOVEMENT_KIND_";
    private static final String ADJUSTMENT_REASON = "STOCK_ADJUSTMENT_REASON_";
    private static final String UNSPECIFIED = "UNSPECIFIED";

    private ProductRestMapper() {}

    public static ProductType parseType(String value) {
        return parse(value, TYPE, ProductType.class);
    }

    public static CategoryKind parseCategoryKind(String value) {
        return parse(value, CATEGORY_KIND, CategoryKind.class);
    }

    public static List<ProductCategoryBody> toCategories(ListProductCategoriesResponse response) {
        return response.getCategoriesList().stream().map(ProductRestMapper::toCategory).toList();
    }

    public static ProductCategoryBody toCategory(ProductCategoryResponse category) {
        return new ProductCategoryBody(category.getId(), category.getCompanyId(), emptyToNull(category.getSystemCode()),
            emptyToNull(category.getName()), emptyToNull(category.getParentId()),
            domainName(category.getKind(), CATEGORY_KIND), category.getActive(), category.getVersion());
    }

    public static List<ProductBrandBody> toBrands(ListProductBrandsResponse response) {
        return response.getBrandsList().stream().map(ProductRestMapper::toBrand).toList();
    }

    public static ProductBrandBody toBrand(ProductBrandResponse brand) {
        return new ProductBrandBody(brand.getId(), brand.getCompanyId(), brand.getName(), brand.getActive(),
            brand.getVersion());
    }

    public static ProductUnit parseUnit(String value) {
        return parse(value, UNIT, ProductUnit.class);
    }

    public static ProductTracking parseTracking(String value) {
        return parse(value, TRACKING, ProductTracking.class);
    }

    public static ProductStatus parseStatus(String value) {
        return parse(value, STATUS, ProductStatus.class);
    }

    public static ProductVariantFilter parseVariantFilter(String value) {
        return parse(value, VARIANT_FILTER, ProductVariantFilter.class);
    }

    public static StockStatus parseStockStatus(String value) {
        return parse(value, STOCK_STATUS, StockStatus.class);
    }

    public static StockAdjustmentReason parseAdjustmentReason(String value) {
        return parse(value, ADJUSTMENT_REASON, StockAdjustmentReason.class);
    }

    public static StockAdjustmentBody toAdjustment(StockAdjustmentResponse response) {
        return new StockAdjustmentBody(response.getId(), response.getNumber(), response.getCountedProducts(),
            response.getChangedProducts(),
            toInstant(response.getCreatedAt()));
    }

    /** REST order ({@code field,direction}) → contract. */
    public static ProductSort parseSort(String value) {
        return switch (value) {
            case "name,asc" -> ProductSort.PRODUCT_SORT_NAME_ASC;
            case "createdAt,desc" -> ProductSort.PRODUCT_SORT_CREATED_AT_DESC;
            default -> null;
        };
    }

    public static PageBody<ProductListItemBody> toProducts(ListProductsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getProductsList().stream().map(ProductRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static ProductListItemBody listItem(ProductListItem productListItem) {
        return new ProductListItemBody(
            productListItem.getId(),
            productListItem.getSku(),
            productListItem.getName(),
            domainName(productListItem.getType(), TYPE),
            emptyToNull(productListItem.getCategoryId()),
            emptyToNull(productListItem.getBrandId()),
            emptyToNull(productListItem.getCost()),
            productListItem.getPrice(),
            emptyToNull(productListItem.getMinStock()),
            emptyToNull(productListItem.getCurrentStock()),
            optionalName(productListItem.getStockStatus(), STOCK_STATUS),
            domainName(productListItem.getStatus(), STATUS),
            emptyToNull(productListItem.getParentId()),
            toAttributes(productListItem.getAttributesList()),
            productListItem.getVariantCount(),
            toUnit(productListItem.getUnit()),
            toUnits(productListItem.getUnitsList()));
    }

    public static PageBody<StockMovementBody> toMovements(ListStockMovementsResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getMovementsList().stream().map(ProductRestMapper::toMovement).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static StockMovementBody toMovement(StockMovement stockMovement) {
        return new StockMovementBody(stockMovement.getId(), domainName(stockMovement.getKind(), MOVEMENT_KIND),
            stockMovement.getQuantity(),
            stockMovement.getStockAfter(), emptyToNull(stockMovement.getDocumentId()),
            emptyToNull(stockMovement.getDocumentNumber()),
            toInstant(stockMovement.getOccurredAt()),
            optionalName(stockMovement.getAdjustmentReason(), ADJUSTMENT_REASON), emptyToNull(stockMovement.getNotes()),
            stockMovement.getWarehouseId(), emptyToNull(stockMovement.getMissing()),
            stockMovement.getLotsList().stream().map(lot -> new StockMovementLotBody(emptyToNull(lot.getLot()),
                emptyToNull(lot.getExpiresOn()), lot.getQuantity())).toList());
    }

    public static StockMovementKind parseMovementKind(String value) {
        return parse(value, MOVEMENT_KIND, StockMovementKind.class);
    }

    public static String movementKind(StockMovementKind kind) {
        return domainName(kind, MOVEMENT_KIND);
    }

    public static SerialStatus parseSerialStatus(String value) {
        return parse(value, SERIAL_STATUS, SerialStatus.class);
    }

    public static String serialStatus(SerialStatus status) {
        return domainName(status, SERIAL_STATUS);
    }

    public static String toTracking(ProductTracking tracking) {
        return domainName(tracking, TRACKING);
    }

    public static String toUnit(ProductUnit unit) {
        return domainName(unit, UNIT);
    }

    public static String stockStatus(StockStatus status) {
        return domainName(status, STOCK_STATUS);
    }

    public static ProductSummaryBody toSummary(ProductSummaryResponse response) {
        return new ProductSummaryBody(response.getTotal(), response.getProducts(), response.getServices(),
            response.getLowOrOutOfStock());
    }

    public static ProductDetailBody toDetail(ProductResponse response) {
        return new ProductDetailBody(
            response.getId(),
            response.getCompanyId(),
            domainName(response.getType(), TYPE),
            response.getName(),
            response.getSku(),
            emptyToNull(response.getCategoryId()),
            emptyToNull(response.getBrandId()),
            emptyToNull(response.getBarcode()),
            domainName(response.getUnit(), UNIT),
            emptyToNull(response.getDescription()),
            emptyToNull(response.getCost()),
            response.getPrice(),
            response.getTaxRate(),
            response.getTaxExempt(),
            response.getTrackInventory(),
            toTracking(response.getTracking()),
            response.hasWarrantyMonths() ? response.getWarrantyMonths() : null,
            emptyToNull(response.getMinStock()),
            emptyToNull(response.getMaxStock()),
            emptyToNull(response.getLocation()),
            emptyToNull(response.getMainSupplierId()),
            emptyToNull(response.getMainSupplierName()),
            domainName(response.getStatus(), STATUS),
            response.getAvailableForSale(),
            response.getAvailableForPurchase(),
            response.getFinalPrice(),
            emptyToNull(response.getGrossProfit()),
            emptyToNull(response.getGrossMargin()),
            emptyToNull(response.getCurrentStock()),
            emptyToNull(response.getInTransit()),
            optionalName(response.getStockStatus(), STOCK_STATUS),
            emptyToNull(response.getStockValue()),
            response.getCreatedBy(),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            response.hasUpdatedAt() ? toInstant(response.getUpdatedAt()) : null,
            response.getVersion(),
            emptyToNull(response.getParentId()),
            toAttributes(response.getAttributesList()),
            response.getHasVariants(),
            toUnits(response.getUnitsList()));
    }

    private static List<ProductUnitBody> toUnits(List<ProductUnitConversion> units) {
        return units.stream().map(other -> new ProductUnitBody(toUnit(other.getUnit()), other.getFactor(), emptyToNull(other.getBarcode()),
            other.getForPurchase(), other.getForSale())).toList();
    }

    private static List<ProductAttributeBody> toAttributes(List<ProductAttribute> attributes) {
        return attributes.stream().map(attribute -> new ProductAttributeBody(attribute.getName(), List.copyOf(attribute.getValuesList())))
            .toList();
    }

    public static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type) {
        if (value == null || value.isBlank() || value.equals(UNSPECIFIED)
                || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            return Enum.valueOf(type, prefix + value);
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    /** In an optional field, UNSPECIFIED means "no value", not a misaligned contract. */
    private static String optionalName(Enum<?> value, String prefix) {
        return value.name().equals(prefix + UNSPECIFIED) ? null : domainName(value, prefix);
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + UNSPECIFIED)) {
            throw unexpectedResponse();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    public static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }

    private static StatusRuntimeException unexpectedResponse() {
        return Status.INTERNAL.withDescription("Unrecognized response from Catalog Service").asRuntimeException();
    }
}
