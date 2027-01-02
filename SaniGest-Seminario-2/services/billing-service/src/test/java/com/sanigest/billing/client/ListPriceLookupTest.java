package com.sanigest.billing.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sanigest.billing.dtos.integration.InvoiceCustomer;
import com.sanigest.billing.dtos.integration.SalePrice;
import com.sanigest.contract.catalog.v1.ListPrice;
import com.sanigest.contract.catalog.v1.PricedLine;
import com.sanigest.contract.catalog.v1.ResolvePricesRequest;
import com.sanigest.contract.catalog.v1.ResolvePricesResponse;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.grpc.catalog.InventoryServiceClient;
import com.sanigest.grpc.catalog.PriceListServiceClient;
import com.sanigest.grpc.catalog.ProductServiceClient;

import io.grpc.Status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

/** The prices billing asks the catalog for on behalf of a customer. */
class ListPriceLookupTest {

    private static final UUID LAPTOP = UUID.fromString("7c9e6679-7425-40de-944b-e07fc1f90ae7");
    private static final UUID LIST = UUID.fromString("a1b2c3d4-e5f6-4a7b-8c9d-0e1f2a3b4c5d");
    private static final InvoiceCustomer CUSTOMER = new InvoiceCustomer(UUID.fromString("b6d0a3c2-1e4f-4a5b-8c7d-9e0f1a2b3c4d"),
        "Comercial Duarte SRL", null, true, null, "WHOLESALE");
    private static final LocalDate DATE = LocalDate.of(2026, 12, 20);
    private static final String TOKEN = "Bearer t";

    private final PriceListServiceClient priceLists = mock(PriceListServiceClient.class);
    private final CatalogProductClient client = new CatalogProductClient(mock(ProductServiceClient.class),
        mock(InventoryServiceClient.class), priceLists);

    private Map<UUID, SalePrice> find() {
        return client.findListPrices(10, CUSTOMER, DATE, Map.of(LAPTOP, new BigDecimal("10.0000")), TOKEN);
    }

    @Test
    void sendsTheCategoryOfTheCustomerAndTheDateOfTheDocument() {
        when(priceLists.resolvePrices(any(), eq(TOKEN))).thenReturn(ResolvePricesResponse.newBuilder().addPrices(ListPrice.newBuilder()
            .setProductId(LAPTOP.toString()).setUnitPrice("40500.00").setPriceListId(LIST.toString()).setPriceListName("Mayoristas"))
            .build());

        assertEquals(Map.of(LAPTOP, new SalePrice(new BigDecimal("40500.00"), LIST, "Mayoristas")), find());
        verify(priceLists).resolvePrices(ResolvePricesRequest.newBuilder().setCompanyId(10).setCustomerId(CUSTOMER.id().toString())
            .setCustomerCategory("WHOLESALE").setDate("2026-12-20")
            .addLines(PricedLine.newBuilder().setProductId(LAPTOP.toString()).setQuantity("10")).build(), TOKEN);
    }

    @Test
    void withoutAnAnswerThereIsNoPrice() {
        when(priceLists.resolvePrices(any(), eq(TOKEN))).thenThrow(Status.UNAVAILABLE.asRuntimeException());
        assertThrows(ServiceException.class, this::find);
    }
}
