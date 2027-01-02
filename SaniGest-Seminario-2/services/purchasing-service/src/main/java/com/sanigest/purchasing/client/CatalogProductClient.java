package com.sanigest.purchasing.client;

import com.sanigest.contract.catalog.v1.FindStockedSerialsRequest;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.GetWarehouseRequest;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.StockedSerial;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.RemoteErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.purchasing.dtos.integration.CatalogProduct;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

/**
 * Products of the purchase lines and warehouses, which live in Catalog Service. They are queried with the user's JWT, so
 * Catalog Service applies its own permission ({@code PRODUCTS_READ}) and the filter by company. Remote call
 * with a
 * deadline: invoke it outside the transaction. Fail-closed: if it cannot be checked, the purchase is not saved.
 */
@Component
public class CatalogProductClient {

    private final ProductServiceClient client;
    private final InventoryServiceClient inventory;

    public CatalogProductClient(ProductServiceClient client, InventoryServiceClient inventory) {
        this.client = Objects.requireNonNull(client, "client");
        this.inventory = Objects.requireNonNull(inventory, "inventory");
    }

    /**
     * @return empty if the product does not exist in the company
     * @throws com.sanigest.errors.exceptions.ServiceException if Catalog Service denies, does not respond or
     * fails
     */
    public Optional<CatalogProduct> find(long companyId, UUID productId, String authorization) {
        try {
            var product = client.getProduct(GetProductRequest.newBuilder()
                .setCompanyId(companyId).setProductId(productId.toString()).build(), authorization);
            return Optional.of(new CatalogProduct(product.getName(),
                product.getType() == ProductType.PRODUCT_TYPE_PRODUCT,
                product.getStatus() == ProductStatus.PRODUCT_STATUS_ACTIVE,
                product.getTracking() == ProductTracking.PRODUCT_TRACKING_LOT,
                product.getTracking() == ProductTracking.PRODUCT_TRACKING_SERIAL,
                product.getCategoryId().isEmpty() ? null : UUID.fromString(product.getCategoryId()),
                product.getHasVariants(), unitName(product.getUnit()),
                product.getUnitsList().stream().filter(ProductUnitConversion::getForPurchase).collect(Collectors.toMap(
                    other -> unitName(other.getUnit()), other -> new BigDecimal(other.getFactor())))));
        } catch (StatusRuntimeException exception) {
            if (exception.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw RemoteErrors.translate(exception.getStatus(), "catalog");
        }
    }

    private static String unitName(ProductUnit unit) {
        return unit.name().replace("PRODUCT_UNIT_", "");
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

    /**
     * Of some serial numbers, those that are in stock, with the warehouse they can leave from: empty if another document set them
     * aside or if they are between two warehouses.
     */
    public Map<String, Optional<UUID>> stockedSerials(long companyId, UUID productId, List<String> serials, String authorization) {
        var request = FindStockedSerialsRequest.newBuilder().setCompanyId(companyId).setProductId(productId.toString())
            .addAllSerials(serials).build();
        try {
            return inventory.findStockedSerials(request, authorization).getSerialsList().stream().collect(Collectors.toMap(
                StockedSerial::getSerial, stockedSerial -> stockedSerial.getWarehouseId()
                .isEmpty() ? Optional.empty() : Optional.of(UUID.fromString(stockedSerial.getWarehouseId()))));
        } catch (StatusRuntimeException exception) {
            throw RemoteErrors.translate(exception.getStatus(), "catalog");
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
}
