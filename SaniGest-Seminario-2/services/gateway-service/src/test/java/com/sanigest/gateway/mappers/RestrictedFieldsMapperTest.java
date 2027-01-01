package com.sanigest.gateway.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.billing.v1.InvoiceTotals;
import com.sanigest.contract.billing.v1.ListInvoicesResponse;
import com.sanigest.contract.catalog.v1.ProductResponse;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductTracking;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.gateway.mappers.catalog.ProductRestMapper;
import com.sanigest.gateway.mappers.invoice.InvoiceRestMapper;

import org.junit.jupiter.api.Test;

/** What a service omits because of permissions reaches the browser as {@code null}: never as "" or as zero. */
class RestrictedFieldsMapperTest {

    @Test
    void productWithoutCostPermissionHasNullCosts() {
        var body = ProductRestMapper.toDetail(ProductResponse.newBuilder().setId("p").setCompanyId(10)
            .setType(ProductType.PRODUCT_TYPE_PRODUCT).setUnit(ProductUnit.PRODUCT_UNIT_UNIT)
            .setTracking(ProductTracking.PRODUCT_TRACKING_NONE).setStatus(ProductStatus.PRODUCT_STATUS_ACTIVE).setPrice("1250.00").setFinalPrice("1475.00").build());
        assertNull(body.cost());
        assertNull(body.grossProfit());
        assertNull(body.grossMargin());
        assertNull(body.stockValue());
        assertEquals("1250.00", body.price());
    }

    @Test
    void invoiceTotalsAreNullWhenTheServiceOmitsThem() {
        assertNull(InvoiceRestMapper.toInvoices(ListInvoicesResponse.getDefaultInstance()).summary());
        assertEquals(2, InvoiceRestMapper.toInvoices(ListInvoicesResponse.newBuilder()
            .setSummary(InvoiceTotals.newBuilder().setCount(2)).build()).summary().count());
    }
}
