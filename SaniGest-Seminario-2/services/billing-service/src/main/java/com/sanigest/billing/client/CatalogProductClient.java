package com.sanigest.billing.client;

import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.billing.dtos.integration.StockDemand;
import com.sanigest.billing.dtos.view.StockShortage;
import com.sanigest.billing.enums.type.ProductType;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.GetWarehouseRequest;
import com.sanigest.contract.catalog.v1.PricedLine;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.ReleaseStockRequest;
import com.sanigest.contract.catalog.v1.ReserveStockRequest;
import com.sanigest.contract.catalog.v1.ResolvePricesRequest;
import com.sanigest.contract.catalog.v1.StockReservationLine;
import com.sanigest.contract.catalog.v1.StockReservationLot;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.PriceListServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Products and services on the invoice lines, which live in Catalog Service. They are queried with the user's JWT, so
 * Catalog Service applies its own permission ({@code PRODUCTS_READ}) and the company filter. Remote call with a
 * deadline: call it outside the transaction. Fail-closed: if it cannot be checked, the invoice is not saved.
 */
@Component
public class CatalogProductClient {

    private final ProductServiceClient client;
    private final InventoryServiceClient inventory;
    private final PriceListServiceClient priceLists;

    public CatalogProductClient(ProductServiceClient client, InventoryServiceClient inventory, PriceListServiceClient priceLists) {
        this.client = Objects.requireNonNull(client, "client");
        this.inventory = Objects.requireNonNull(inventory, "inventory");
        this.priceLists = Objects.requireNonNull(priceLists, "priceLists");
    }

    /**
     * @return empty if the item does not exist in the company
     * @throws com.sanigest.errors.exceptions.ServiceException if Catalog Service denies, does not answer or
     * fails
     */
    public Optional<CatalogItem> find(long companyId, UUID productId, String authorization) {
        try {
            var product = client.getProduct(GetProductRequest.newBuilder()
                .setCompanyId(companyId).setProductId(productId.toString()).build(), authorization);
            ProductType type = switch (product.getType()) {
                case PRODUCT_TYPE_PRODUCT -> ProductType.PRODUCT;
                case PRODUCT_TYPE_SERVICE -> ProductType.SERVICE;
                default -> null;
            };
            return Optional.of(new CatalogItem(product.getName(), type,
                product.getStatus() == ProductStatus.PRODUCT_STATUS_ACTIVE, parseStock(product.getCurrentStock()),
                parsePrice(product.getPrice()),
                unitLabel(product.getUnit()), product.getTracking() == ProductTracking.PRODUCT_TRACKING_LOT,
                product.getTracking() == ProductTracking.PRODUCT_TRACKING_SERIAL,
                product.getCategoryId().isEmpty() ? null : UUID.fromString(product.getCategoryId()),
                product.getParentId().isEmpty() ? null : UUID.fromString(product.getParentId()),
                product.getParentName().isEmpty() ? null : product.getParentName(), product.getHasVariants(),
                product.getUnitsList().stream().filter(ProductUnitConversion::getForSale).collect(Collectors.toMap(
                    other -> unitLabel(other.getUnit()), other -> new BigDecimal(other.getFactor())))));
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw RemoteErrors.translate(exception.getStatus(), "catalog");
        }
    }

    /**
     * What the customer's price lists say. Fail-closed: without an answer the document is not saved with another price.
     *
     * @param date       of the document
     * @param quantities of each item in the whole document, in its own unit
     * @return only the items that have a price in some list; the others keep their own one
     */
    public Map<UUID, SalePrice> findListPrices(long companyId, InvoiceCustomer customer, LocalDate date,
            Map<UUID, BigDecimal> quantities, String authorization) {
        var request = ResolvePricesRequest.newBuilder().setCompanyId(companyId).setCustomerId(customer.id().toString())
            .setCustomerCategory(customer.category() == null ? "" : customer.category()).setDate(date.toString());
        quantities.forEach((productId, quantity) ->
            request.addLines(PricedLine.newBuilder().setProductId(productId.toString()).setQuantity(toPlainText(quantity))));
        try {
            var prices = new HashMap<UUID, SalePrice>();
            priceLists.resolvePrices(request.build(), authorization).getPricesList().forEach(price ->
                prices.put(UUID.fromString(price.getProductId()), new SalePrice(parsePrice(price.getUnitPrice()),
                    UUID.fromString(price.getPriceListId()), price.getPriceListName())));
            return prices;
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "catalog");
        }
    }

    /** The product's own one is only printed: an unknown one does not prevent invoicing. */
    private static String unitLabel(ProductUnit unit) {
        return switch (unit) {
            case PRODUCT_UNIT_UNSPECIFIED, UNRECOGNIZED -> null;
            default -> unit.name().substring("PRODUCT_UNIT_".length());
        };
    }

    /**
     * The warehouse a document is about to use.
     *
     * @param warehouseId {@code null}: the company's default one
     * @throws ServiceException INVALID_ARGUMENT in {@code warehouseId} if it is not the company's or is inactive
     */
    public UUID requireWarehouse(long companyId, UUID warehouseId, String authorization) {
        var request = GetWarehouseRequest.newBuilder().setCompanyId(companyId)
            .setWarehouseId(warehouseId == null ? "" : warehouseId.toString()).build();
        try {
            return UUID.fromString(inventory.getWarehouse(request, authorization).getId());
        } catch (StatusRuntimeException exception) {
            throw warehouseError(exception.getStatus());
        }
    }

    /** Catalog Service already writes the warehouse's problem for the user; the rest is translated as always. */
    private static ServiceException warehouseError(Status status) {
        String detail = status.getDescription();
        if (status.getCode() == Status.Code.INVALID_ARGUMENT && detail != null && detail.startsWith("warehouseId: ")) {
            return new ServiceException(ErrorCode.INVALID_ARGUMENT, detail);
        }
        return RemoteErrors.translate(status, "catalog");
    }

    /**
     * Sets stock aside for an invoice about to be issued (all or nothing, idempotent by {@code reservationId}).
     *
     * @param warehouseId {@code null}: the company's default one
     * @return the lots chosen and the products that fall short; empty if it was reserved
     * @throws ServiceException if Catalog Service denies, does not answer or fails: the invoice is not issued
     */
    public List<StockShortage> reserve(long companyId, UUID reservationId, UUID warehouseId,
            Map<UUID, StockDemand> demand, String authorization) {
        var request = ReserveStockRequest.newBuilder().setCompanyId(companyId)
            .setReservationId(reservationId.toString())
            .setWarehouseId(warehouseId == null ? "" : warehouseId.toString());
        demand.forEach((productId, wanted) -> {
            var line = StockReservationLine.newBuilder().setProductId(productId.toString())
                .setQuantity(toPlainText(wanted.quantity()));
            wanted.lots().forEach((lot, quantity) ->
                line.addLots(StockReservationLot.newBuilder().setLot(lot).setQuantity(toPlainText(quantity))));
            request.addLines(line);
        });
        try {
            return inventory.reserveStock(request.build(), authorization).getShortagesList().stream()
                .map(stockShortage -> new StockShortage(UUID.fromString(stockShortage.getProductId()),
                    stockShortage.getLot().isEmpty() ? null : stockShortage.getLot(),
                    new BigDecimal(stockShortage.getAvailable()), stockShortage.getExpired())).toList();
        } catch (StatusRuntimeException exception) {
            throw warehouseError(exception.getStatus());
        }
    }

    private static String toPlainText(BigDecimal quantity) {
        return quantity.stripTrailingZeros().toPlainString();
    }

    /** Returns what was set aside for an invoice that was not issued. */
    public void release(long companyId, UUID reservationId, String authorization) {
        try {
            inventory.releaseStock(ReleaseStockRequest.newBuilder().setCompanyId(companyId)
                .setReservationId(reservationId.toString()).build(), authorization);
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "catalog");
        }
    }

    /**
     * Sale price without ITBIS: it is the one the invoice uses. Fail-closed: if it is missing or not a valid amount, the
     * invoice is not saved (the price sent by the client is never used).
     */
    static BigDecimal parsePrice(String value) {
        try {
            var price = new BigDecimal(value == null ? "" : value.strip());
            if (price.signum() >= 0) {
                return price;
            }
        } catch (NumberFormatException exception) {
            // falls through to the common error
        }
        throw new ServiceException(ErrorCode.INTERNAL, "The item's price could not be obtained from the catalog");
    }

    /**
     * Empty = does not track stock. Fail-closed: a value that is not a number is not interpreted as "no limit" (it
     * would allow selling without stock), but prevents saving the invoice.
     */
    static BigDecimal parseStock(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.strip());
        } catch (NumberFormatException exception) {
            throw new ServiceException(ErrorCode.INTERNAL, "The stock could not be checked in the catalog");
        }
    }
}
