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
 * Productos de las líneas de compra, que viven en Catalog Service. Se consultan con el JWT del usuario, así que
 * Catalog Service aplica su propio permiso ({@code PRODUCTS_READ}) y el filtro por empresa. Llamada remota con
 * deadline: invocarla fuera de la transacción. Fail-closed: si no se puede comprobar, la compra no se guarda.
 */
@Component
public class CatalogProductClient {

    private final ProductServiceClient client;

    public CatalogProductClient(ProductServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * @return vacío si el producto no existe en la empresa
     * @throws com.sanigest.errors.ServiceException si Catalog Service deniega, no responde o falla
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
