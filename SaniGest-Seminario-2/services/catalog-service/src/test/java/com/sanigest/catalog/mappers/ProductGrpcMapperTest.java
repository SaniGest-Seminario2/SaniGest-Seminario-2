package com.sanigest.catalog.mappers;

import static com.sanigest.catalog.support.ProductCommands.*;
import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.catalog.dtos.view.ProductDetail;
import com.sanigest.catalog.dtos.view.ProductListRow;
import com.sanigest.catalog.entity.Product;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.catalog.enums.category.SystemCategory;
import com.sanigest.contract.catalog.v1.CreateProductRequest;
import com.sanigest.contract.catalog.v1.CreateProductVariantsRequest;
import com.sanigest.contract.catalog.v1.NewProductVariant;
import com.sanigest.contract.catalog.v1.ProductAttribute;
import com.sanigest.contract.catalog.v1.ListProductsRequest;
import com.sanigest.contract.catalog.v1.ProductCategory;
import com.sanigest.contract.catalog.v1.ProductStatus;
import com.sanigest.contract.catalog.v1.ProductType;
import com.sanigest.contract.catalog.v1.ProductUnit;
import com.sanigest.contract.catalog.v1.ProductUnitConversion;
import com.sanigest.contract.catalog.v1.StockStatus;
import com.sanigest.contract.catalog.v1.UpdateProductRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import jakarta.validation.Validation;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

class ProductGrpcMapperTest {

    private static final UUID ACTOR = UUID.fromString("16e6b328-d953-4ebc-a277-c301a0ac182d");
    private static final UUID SUPPLIER = UUID.fromString("2c1f9a3e-5b7d-4e8f-9a0b-1c2d3e4f5a6b");

    private final ProductGrpcMapper mapper =
        new ProductGrpcMapper(Validation.buildDefaultValidatorFactory().getValidator());

    @Test
    void normalizesTextsAndDecimals() {
        var command = mapper.toCommand(valid().setName("  Tinta ").setSku(" ").setCost("850").setPrice("1250.5")
            .setTrackInventory(true).setInitialStock("2.50000").setMinStock("5.0")
            .setMainSupplierId(SUPPLIER.toString()).setWarehouseId(ACTOR.toString()).build());
        assertEquals("Tinta", command.name());
        assertNull(command.sku());
        assertNull(command.categoryId());
        assertNull(command.brandId());
        assertEquals(ACTOR, mapper.toCommand(valid().setCategoryId(ACTOR.toString()).build()).categoryId());
        assertInvalid("categoryId: categoryNotFound", () -> mapper.toCommand(valid().setCategoryId("TECHNOLOGY").build()));
        assertEquals(dec("850.00"), command.cost());
        assertEquals(dec("1250.50"), command.price());
        assertEquals(0, command.initialStock().compareTo(dec("2.5")));
        assertEquals(SUPPLIER, command.mainSupplierId());
        assertEquals(ACTOR, command.warehouseId());
        assertNull(mapper.toCommand(valid().build()).warehouseId());
        assertInvalid("warehouseId: warehouseNotFound", () -> mapper.toCommand(valid().setWarehouseId("ALM-02").build()));
    }

    @Test
    void reportsEveryMissingField() {
        assertInvalid("companyId: positiveId; cost: required; name: required; price: required; status: required; taxRate: required; type: required; unit: required", () -> mapper.toCommand(CreateProductRequest.getDefaultInstance()));
    }

    @Test
    void rejectsInvalidAmountsQuantitiesAndLengths() {
        for (String amount : new String[] {"-1", "1.005", "1e5", "abc", "12345678901234", "1,000.00"}) {
            assertInvalid("cost: invalidMoney",
                () -> mapper.toCommand(valid().setCost(amount).build()));
        }
        assertInvalid("initialStock: invalidQuantity; maxStock: invalidQuantity; minStock: maxDecimals(max=4)",
            () -> mapper.toCommand(valid().setTrackInventory(true).setInitialStock("-1").setMinStock("1.00001")
                .setMaxStock("1234567890123").build()));
        assertInvalid("taxRate: valueNotAllowedList(values=18.00, 16.00, 0.00)",
            () -> mapper.toCommand(valid().setTaxRate("17.00").build()));
        assertInvalid("mainSupplierId: supplierNotFound; name: maxCharacters(max=200); sku: maxCharacters(max=50)",
            () -> mapper.toCommand(valid().setName("a".repeat(201)).setSku("a".repeat(51)).setMainSupplierId("1-1-1-1-1")
                .build()));
    }

    @Test
    void updateRejectsInitialStockAndAnInvalidIdIsNotFound() {
        var request = UpdateProductRequest.newBuilder().setProductId(SUPPLIER.toString()).setVersion(3)
            .setProduct(valid()).build();
        assertEquals(3, mapper.toCommand(request).expectedVersion());
        assertInvalid("initialStock: fieldNotAllowed", () -> mapper.toCommand(request.toBuilder()
            .setProduct(valid().setTrackInventory(true).setInitialStock("5")).build()));
        assertInvalid("warehouseId: fieldNotAllowed", () -> mapper.toCommand(request.toBuilder()
            .setProduct(valid().setTrackInventory(true).setWarehouseId(ACTOR.toString())).build()));
        for (String id : new String[] {"", "abc", "1-1-1-1-1"}) {
            assertEquals(ErrorCode.NOT_FOUND,
                assertThrows(ServiceException.class, () -> mapper.toProductId(id)).getCode());
        }
    }

    @Test
    void variantsReportEveryProblemWithItsPosition() {
        var request = CreateProductVariantsRequest.newBuilder().setCompanyId(10).setProductId(SUPPLIER.toString()).setVersion(3)
            .setTrackInventory(true).setMinStock("2")
            .addAttributes(ProductAttribute.newBuilder().setName(" Talla ").addValues(" M "))
            .addVariants(NewProductVariant.newBuilder().addValues("M ").setPrice("1500")).build();
        var command = mapper.toCommand(request);
        assertEquals(3, command.expectedVersion());
        assertEquals(List.of(new com.sanigest.catalog.dtos.view.ProductAttribute("Talla", List.of("M"))), command.attributes());
        var variant = command.variants().getFirst();
        assertEquals(List.of("M"), variant.values());
        assertEquals(dec("1500.00"), variant.price());
        assertNull(variant.cost());
        assertNull(variant.sku());
        assertInvalid("variants[1].cost: invalidMoney; variants[1].initialStock: invalidQuantity; variants[1].sku: maxCharacters(max=50)",
            () -> mapper.toCommand(request.toBuilder().addVariants(NewProductVariant.newBuilder().setCost("-1").setInitialStock("-1")
                .setSku("a".repeat(51))).build()));
    }

    @Test
    void otherUnitsAreReadAndReturned() {
        var box = ProductUnitConversion.newBuilder().setUnit(ProductUnit.PRODUCT_UNIT_BOX).setFactor("12.50")
            .setBarcode(" 7460 ").setForSale(true).build();
        var command = mapper.toCommand(valid().addUnits(box).build());
        assertEquals(List.of(new UnitConversion(10, com.sanigest.catalog.enums.type.ProductUnit.BOX, dec("12.5"), "7460", false, true)), command.units());
        var product = Product.create(command, "PRO-005", ACTOR);
        var returned = box.toBuilder().setFactor("12.5").setBarcode("7460").build();
        assertEquals(List.of(returned), mapper.toResponse(new ProductDetail(product, null, null, true)).getUnitsList());
        assertEquals(List.of(returned), mapper.toListItem(new ProductListRow(product, 0, true)).getUnitsList());
        assertInvalid("units[0].factor: required; units[0].unit: required; units[1].factor: maxDecimals(max=6)",
            () -> mapper.toCommand(valid().addUnits(ProductUnitConversion.getDefaultInstance())
                .addUnits(box.toBuilder().setFactor("0.1234567")).build()));
    }

    @Test
    void responseCarriesCalculatedValuesWithoutTrailingZeros() {
        var product = Product.create(withSupplier(tracked(10, "Tinta", "PRO-005", "3.0000", "5.5000"), SUPPLIER),
            "PRO-005", ACTOR);
        var response = mapper.toResponse(new ProductDetail(product, "Sol", "Camiseta", true));
        assertEquals("1475.00", response.getFinalPrice());
        assertEquals("Camiseta", response.getParentName());
        assertEquals("400.00", response.getGrossProfit());
        assertEquals("32.00", response.getGrossMargin());
        assertEquals("3", response.getCurrentStock());
        assertEquals("5.5", response.getMinStock());
        assertEquals("", response.getMaxStock());
        assertEquals("2550.00", response.getStockValue());
        assertEquals(StockStatus.STOCK_STATUS_LOW, response.getStockStatus());
        assertEquals(SystemCategory.TECHNOLOGY.idFor(10).toString(), response.getCategoryId());
        assertEquals("", response.getBrandId());
        assertEquals("Sol", response.getMainSupplierName());
        assertEquals("5.5", mapper.toListItem(new ProductListRow(product, 0, true)).getMinStock());
        assertEquals("850.00", mapper.toListItem(new ProductListRow(product, 0, true)).getCost());
    }

    @Test
    void withoutCostPermissionNothingRevealsTheCost() {
        var product = Product.create(tracked(10, "Tinta", "PRO-005", "3.0000", "5.5000"), "PRO-005", ACTOR);
        var response = mapper.toResponse(new ProductDetail(product, null, null, false));
        assertEquals("", response.getCost());
        assertEquals("", response.getGrossProfit());
        assertEquals("", response.getGrossMargin());
        assertEquals("", response.getStockValue());
        assertEquals("", mapper.toListItem(new ProductListRow(product, 0, false)).getCost());
        // What it needs to sell still arrives.
        assertEquals("1250.00", response.getPrice());
        assertEquals("1475.00", response.getFinalPrice());
        assertEquals("3", response.getCurrentStock());
    }

    @Test
    void untrackedArticleHasNoStockData() {
        var product = Product.create(service(10, "Consultoría", "SER-001"), "SER-001", ACTOR);
        var response = mapper.toResponse(new ProductDetail(product, null, null, true));
        assertEquals("", response.getCurrentStock());
        assertEquals("", response.getStockValue());
        assertEquals(StockStatus.STOCK_STATUS_UNSPECIFIED, response.getStockStatus());
        assertEquals("", response.getMainSupplierName());
    }

    @Test
    void queryAppliesDefaultsAndLimits() {
        var query = mapper.toQuery(ListProductsRequest.newBuilder().setCompanyId(10).build());
        assertEquals(20, query.size());
        assertNull(query.type());
        assertNull(query.stockStatus());
        assertEquals("", query.code());
        assertThrows(ServiceException.class,
            () -> mapper.toQuery(ListProductsRequest.newBuilder().setCompanyId(10).setCode("7".repeat(51)).build()));
        assertThrows(ServiceException.class,
            () -> mapper.toQuery(ListProductsRequest.newBuilder().setCompanyId(10).setSize(101).build()));
    }

    /** {@code UNSPECIFIED} and {@code UNRECOGNIZED} do not exist in the domain. */
    @Test
    void everyContractEnumHasItsDomainValue() {
        assertEquals(ProductType.values().length - 2, com.sanigest.catalog.enums.type.ProductType.values().length);
        assertEquals(ProductUnit.values().length - 2, com.sanigest.catalog.enums.type.ProductUnit.values().length);
        assertEquals(StockStatus.values().length - 2, com.sanigest.catalog.enums.status.StockStatus.values().length);
        for (var unit : com.sanigest.catalog.enums.type.ProductUnit.values()) ProductUnit.valueOf("PRODUCT_UNIT_" + unit);
        for (var stockStatus : com.sanigest.catalog.enums.status.StockStatus.values()) StockStatus.valueOf("STOCK_STATUS_"
            + stockStatus);
    }

    private static CreateProductRequest.Builder valid() {
        return CreateProductRequest.newBuilder().setCompanyId(10).setType(ProductType.PRODUCT_TYPE_PRODUCT)
            .setName("Tinta").setUnit(ProductUnit.PRODUCT_UNIT_UNIT).setCost("850.00").setPrice("1250.00")
            .setTaxRate("18.00").setStatus(ProductStatus.PRODUCT_STATUS_ACTIVE);
    }

    private static void assertInvalid(String message, Executable action) {
        var exception = assertThrows(ServiceException.class, action);
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertEquals(message, exception.getMessage());
    }
}
