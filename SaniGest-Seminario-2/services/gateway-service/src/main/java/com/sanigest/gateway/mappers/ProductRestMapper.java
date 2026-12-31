package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.catalog.v1.ListProductsResponse;
import com.sanigest.contract.catalog.v1.ListStockMovementsResponse;
import com.sanigest.contract.catalog.v1.ProductCategory;
import com.sanigest.contract.catalog.v1.ProductListItem;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductSort;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductSummaryResponse;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.SerialStatus;
import com.sanigest.contract.catalog.v1.StockAdjustmentReason;
import com.sanigest.contract.catalog.v1.StockAdjustmentResponse;
import com.sanigest.contract.catalog.v1.StockMovement;
import com.sanigest.contract.catalog.v1.StockMovementKind;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.ProductDetailBody;
import com.sanigest.gateway.dtos.ProductListItemBody;
import com.sanigest.gateway.dtos.ProductSummaryBody;
import com.sanigest.gateway.dtos.StockAdjustmentBody;
import com.sanigest.gateway.dtos.StockMovementBody;
import com.sanigest.gateway.dtos.StockMovementLotBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of products and services. In REST enums have no prefix ({@code SERVICE}); in the contract,
 * they do ({@code PRODUCT_TYPE_SERVICE}). An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class ProductRestMapper {

    public static final String TYPES = "PRODUCT, SERVICE";
    public static final String CATEGORIES = "OFFICE_SUPPLIES, TECHNOLOGY, MERCHANDISE, FOOD_AND_BEVERAGES, CONSULTING, "
        + "MAINTENANCE, PROFESSIONAL_SERVICES, OTHER";
    public static final String UNITS = "UNIT, BOX, PACKAGE, POUND, KILOGRAM, LITER, METER, SERVICE, HOUR, DAY, MONTH, "
        + "PROJECT";
    public static final String TRACKINGS = "NONE, LOT, SERIAL";
    public static final String STATUSES = "ACTIVE, INACTIVE";
    public static final String STOCK_STATUSES = "AVAILABLE, AT_MINIMUM, LOW, OUT_OF_STOCK";
    public static final String SERIAL_STATUSES = "IN_STOCK, SOLD, RETURNED_TO_SUPPLIER, LOST";
    public static final String ADJUSTMENT_REASONS = "COUNT, DAMAGE, LOSS, CORRECTION, EXPIRED";
    public static final String MOVEMENT_KINDS = "INITIAL, OPENING, PURCHASE, SALE, CUSTOMER_RETURN, SUPPLIER_RETURN, ADJUSTMENT, "
        + "REVALUATION, TRANSFER_OUT, TRANSFER_IN";
    public static final String SORTS = "name,asc, createdAt,desc";

    private static final String TYPE = "PRODUCT_TYPE_";
    private static final String CATEGORY = "PRODUCT_CATEGORY_";
    private static final String UNIT = "PRODUCT_UNIT_";
    private static final String TRACKING = "PRODUCT_TRACKING_";
    private static final String STATUS = "PRODUCT_STATUS_";
    private static final String STOCK_STATUS = "STOCK_STATUS_";
    private static final String SERIAL_STATUS = "SERIAL_STATUS_";
    private static final String MOVEMENT_KIND = "STOCK_MOVEMENT_KIND_";
    private static final String ADJUSTMENT_REASON = "STOCK_ADJUSTMENT_REASON_";
    private static final String UNSPECIFIED = "UNSPECIFIED";

    private ProductRestMapper() {}

    public static ProductType parseType(String value) {
        return parse(value, TYPE, ProductType.class);
    }

    public static ProductCategory parseCategory(String value) {
        return parse(value, CATEGORY, ProductCategory.class);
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

    public static StockStatus parseStockStatus(String value) {
        return parse(value, STOCK_STATUS, StockStatus.class);
    }

    public static StockAdjustmentReason parseAdjustmentReason(String value) {
        return parse(value, ADJUSTMENT_REASON, StockAdjustmentReason.class);
    }

    public static StockAdjustmentBody adjustment(StockAdjustmentResponse r) {
        return new StockAdjustmentBody(r.getId(), r.getNumber(), r.getCountedProducts(), r.getChangedProducts(),
            instant(r.getCreatedAt()));
    }

    /** REST order ({@code field,direction}) → contract. */
    public static ProductSort parseSort(String value) {
        return switch (value) {
            case "name,asc" -> ProductSort.PRODUCT_SORT_NAME_ASC;
            case "createdAt,desc" -> ProductSort.PRODUCT_SORT_CREATED_AT_DESC;
            default -> null;
        };
    }

    public static PageBody<ProductListItemBody> products(ListProductsResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getProductsList().stream().map(ProductRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static ProductListItemBody listItem(ProductListItem p) {
        return new ProductListItemBody(
            p.getId(),
            p.getSku(),
            p.getName(),
            domainName(p.getType(), TYPE),
            optionalName(p.getCategory(), CATEGORY),
            emptyToNull(p.getCost()),
            p.getPrice(),
            emptyToNull(p.getMinStock()),
            emptyToNull(p.getCurrentStock()),
            optionalName(p.getStockStatus(), STOCK_STATUS),
            domainName(p.getStatus(), STATUS));
    }

    public static PageBody<StockMovementBody> movements(ListStockMovementsResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getMovementsList().stream().map(ProductRestMapper::movement).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static StockMovementBody movement(StockMovement m) {
        return new StockMovementBody(m.getId(), domainName(m.getKind(), MOVEMENT_KIND), m.getQuantity(),
            m.getStockAfter(), emptyToNull(m.getDocumentId()), emptyToNull(m.getDocumentNumber()),
            instant(m.getOccurredAt()), optionalName(m.getAdjustmentReason(), ADJUSTMENT_REASON), emptyToNull(m.getNotes()),
            m.getWarehouseId(), emptyToNull(m.getMissing()),
            m.getLotsList().stream().map(lot -> new StockMovementLotBody(emptyToNull(lot.getLot()),
                emptyToNull(lot.getExpiresOn()), lot.getQuantity())).toList());
    }

    public static StockMovementKind parseMovementKind(String value) {
        return parse(value, MOVEMENT_KIND, StockMovementKind.class);
    }

    static String movementKind(StockMovementKind kind) {
        return domainName(kind, MOVEMENT_KIND);
    }

    public static SerialStatus parseSerialStatus(String value) {
        return parse(value, SERIAL_STATUS, SerialStatus.class);
    }

    static String serialStatus(SerialStatus status) {
        return domainName(status, SERIAL_STATUS);
    }

    static String tracking(ProductTracking tracking) {
        return domainName(tracking, TRACKING);
    }

    static String unit(ProductUnit unit) {
        return domainName(unit, UNIT);
    }

    static String stockStatus(StockStatus status) {
        return domainName(status, STOCK_STATUS);
    }

    public static ProductSummaryBody summary(ProductSummaryResponse r) {
        return new ProductSummaryBody(r.getTotal(), r.getProducts(), r.getServices(), r.getLowOrOutOfStock());
    }

    public static ProductDetailBody detail(ProductResponse r) {
        return new ProductDetailBody(
            r.getId(),
            r.getCompanyId(),
            domainName(r.getType(), TYPE),
            r.getName(),
            r.getSku(),
            optionalName(r.getCategory(), CATEGORY),
            emptyToNull(r.getBarcode()),
            domainName(r.getUnit(), UNIT),
            emptyToNull(r.getDescription()),
            emptyToNull(r.getCost()),
            r.getPrice(),
            r.getTaxRate(),
            r.getTaxExempt(),
            r.getTrackInventory(),
            tracking(r.getTracking()),
            r.hasWarrantyMonths() ? r.getWarrantyMonths() : null,
            emptyToNull(r.getMinStock()),
            emptyToNull(r.getMaxStock()),
            emptyToNull(r.getLocation()),
            emptyToNull(r.getMainSupplierId()),
            emptyToNull(r.getMainSupplierName()),
            domainName(r.getStatus(), STATUS),
            r.getAvailableForSale(),
            r.getAvailableForPurchase(),
            r.getFinalPrice(),
            emptyToNull(r.getGrossProfit()),
            emptyToNull(r.getGrossMargin()),
            emptyToNull(r.getCurrentStock()),
            emptyToNull(r.getInTransit()),
            optionalName(r.getStockStatus(), STOCK_STATUS),
            emptyToNull(r.getStockValue()),
            r.getCreatedBy(),
            r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null,
            r.getVersion());
    }

    static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type) {
        if (value == null || value.isBlank() || value.equals(UNSPECIFIED)
                || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            return Enum.valueOf(type, prefix + value);
        } catch (IllegalArgumentException e) {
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
            throw unexpected();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private static StatusRuntimeException unexpected() {
        return Status.INTERNAL.withDescription("Unrecognized response from Catalog Service").asRuntimeException();
    }
}
