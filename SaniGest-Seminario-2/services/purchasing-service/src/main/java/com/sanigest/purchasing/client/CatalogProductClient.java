package com.sanigest.purchasing.client;

import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.grpc.catalog.ProductServiceClient;
import com.sanigest.purchasing.dtos.CatalogProduct;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Products of the purchase lines, which live in Catalog Service. They are queried with the user's JWT, so
 * Catalog Service applies its own permission ({@code PRODUCTS_READ}) and the filter by company. Remote call
 * with a
 * deadline: invoke it outside the transaction. Fail-closed: if it cannot be checked, the purchase is not saved.
 */
@Component
public class CatalogProductClient {

    private final ProductServiceClient client;

    public CatalogProductClient(ProductServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * @return empty if the product does not exist in the company
     * @throws com.sanigest.errors.ServiceException if Catalog Service denies, does not respond or
     * fails
     */
    public Optional<CatalogProduct> find(long companyId, UUID productId, String authorization) {
        try {
            var product = client.getProduct(GetProductRequest.newBuilder()
                .setCompanyId(companyId).setProductId(productId.toString()).build(), authorization);
            return Optional.of(new CatalogProduct(product.getName(),
                product.getType() == ProductType.PRODUCT_TYPE_PRODUCT,
                product.getStatus() == ProductStatus.PRODUCT_STATUS_ACTIVE));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw RemoteErrors.translate(e.getStatus(), "catálogo");
        }
    }
}
