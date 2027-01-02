package com.sanigest.billing.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.sanigest.billing.dtos.integration.CatalogItem;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.PriceListServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** What billing understands of an item that is a variant, the parent of some, or neither. */
class CatalogItemLookupTest {

    private static final UUID PARENT = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final String TOKEN = "Bearer t";

    private final ProductServiceClient products = mock(ProductServiceClient.class);
    private final CatalogProductClient client = new CatalogProductClient(products, mock(InventoryServiceClient.class),
        mock(PriceListServiceClient.class));

    @Test
    void aVariantBringsItsParent() {
        var item = find(response().setName("Camiseta - M").setParentId(PARENT.toString()).setParentName("Camiseta"));
        assertEquals(PARENT, item.parentId());
        assertEquals("Camiseta", item.parentName());
        assertFalse(item.hasVariants());
    }

    @Test
    void theRestHaveNone() {
        var item = find(response().setName("Camiseta").setHasVariants(true));
        assertNull(item.parentId());
        assertNull(item.parentName());
        assertTrue(item.hasVariants());
    }

    @Test
    void onlyTheUnitsItIsSoldInCount() {
        var unit = ProductUnitConversion.newBuilder().setFactor("12.5");
        var item = find(response().setUnit(ProductUnit.PRODUCT_UNIT_UNIT)
            .addUnits(unit.setUnit(ProductUnit.PRODUCT_UNIT_PACKAGE).setForPurchase(true))
            .addUnits(unit.setUnit(ProductUnit.PRODUCT_UNIT_BOX).setForSale(true)));
        assertEquals("UNIT", item.unit());
        assertEquals(Map.of("BOX", new BigDecimal("12.5")), item.otherUnits());
    }

    private CatalogItem find(ProductResponse.Builder response) {
        when(products.getProduct(any(), eq(TOKEN))).thenReturn(response.build());
        return client.find(10, UUID.randomUUID(), TOKEN).orElseThrow();
    }

    private static ProductResponse.Builder response() {
        return ProductResponse.newBuilder().setType(ProductType.PRODUCT_TYPE_PRODUCT).setStatus(ProductStatus.PRODUCT_STATUS_ACTIVE)
            .setPrice("500.00");
    }
}
