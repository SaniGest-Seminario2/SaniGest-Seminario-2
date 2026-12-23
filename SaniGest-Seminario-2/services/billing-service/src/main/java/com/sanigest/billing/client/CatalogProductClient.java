package com.sanigest.billing.client;

import com.sanigest.billing.dtos.CatalogItem;
import com.sanigest.billing.enums.ProductType;
import com.sanigest.contract.catalog.v1.GetProductRequest;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.grpc.catalog.ProductServiceClient;

import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.math.BigDecimal;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Component;

/**
 * Productos y servicios de las líneas de factura, que viven en Catalog Service. Se consultan con el JWT del usuario,
 * así que Catalog Service aplica su propio permiso ({@code PRODUCTS_READ}) y el filtro por empresa. Llamada remota con
 * deadline: invocarla fuera de la transacción. Fail-closed: si no se puede comprobar, la factura no se guarda.
 */
@Component
public class CatalogProductClient {

    private final ProductServiceClient client;

    public CatalogProductClient(ProductServiceClient client) {
        this.client = Objects.requireNonNull(client, "client");
    }

    /**
     * @return vacío si el artículo no existe en la empresa
     * @throws com.sanigest.errors.ServiceException si Catalog Service deniega, no responde o falla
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
                product.getStatus() == ProductStatus.PRODUCT_STATUS_ACTIVE, stock(product.getCurrentStock()),
                price(product.getPrice())));
        } catch (StatusRuntimeException e) {
            if (e.getStatus().getCode() == Status.Code.NOT_FOUND) {
                return Optional.empty();
            }
            throw RemoteErrors.translate(e.getStatus(), "catálogo");
        }
    }

    /**
     * Precio de venta sin ITBIS: es el que usa la factura. Fail-closed: si falta o no es un importe válido, la factura no
     * se guarda (nunca se toma el precio que envía el cliente).
     */
    static BigDecimal price(String value) {
        try {
            var price = new BigDecimal(value == null ? "" : value.strip());
            if (price.signum() >= 0) {
                return price;
            }
        } catch (NumberFormatException e) {
            // cae al error común
        }
        throw new ServiceException(ErrorCode.INTERNAL, "No se pudo obtener el precio del artículo en el catálogo");
    }

    /**
     * Vacío = no controla existencias. Fail-closed: un valor que no es un número no se interpreta como "sin límite"
     * (permitiría vender sin stock), sino que impide guardar la factura.
     */
    static BigDecimal stock(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.strip());
        } catch (NumberFormatException e) {
            throw new ServiceException(ErrorCode.INTERNAL, "No se pudieron comprobar las existencias en el catálogo");
        }
    }
}
