package com.sanigest.purchasing.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersRequest;
import com.sanigest.contract.purchasing.v1.UpdateSupplierRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.category.SupplierCategory;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;
import com.sanigest.purchasing.support.SupplierCommands;

import jakarta.validation.Validation;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class SupplierGrpcMapperTest {

    private final SupplierGrpcMapper mapper =
        new SupplierGrpcMapper(Validation.buildDefaultValidatorFactory().getValidator());

    @Test
    void appliesFormDefaultsAndNormalizesOptionalTexts() {
        var command = mapper.toCommand(CreateSupplierRequest.newBuilder()
            .setCompanyId(10).setName("  Distribuidora Sol ").setEmail(" Compras@Sol.DO ").setContactName("   ")
            .build());

        assertEquals("Distribuidora Sol", command.name());
        assertEquals("compras@sol.do", command.email());
        assertNull(command.contactName());
        assertEquals(SupplyType.BOTH, command.supplyType());
        assertNull(command.category());
        assertEquals(SupplierPaymentTerm.CASH, command.paymentTerm());
        assertNull(command.creditTermDays());
        assertEquals(SupplierStatus.ACTIVE, command.status());
    }

    @Test
    void mapsEveryDropdown() {
        var command = mapper.toCommand(CreateSupplierRequest.newBuilder().setCompanyId(1).setName("Sol")
            .setSupplyType(com.sanigest.contract.purchasing.v1.SupplyType.SUPPLY_TYPE_SERVICES)
            .setCategory(com.sanigest.contract.purchasing.v1.SupplierCategory.SUPPLIER_CATEGORY_PROFESSIONAL_SERVICES)
            .setPaymentTerm(com.sanigest.contract.purchasing.v1.SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_BOTH)
            .setCreditTermDays(60)
            .setStatus(com.sanigest.contract.purchasing.v1.SupplierStatus.SUPPLIER_STATUS_INACTIVE).build());
        assertEquals(SupplyType.SERVICES, command.supplyType());
        assertEquals(SupplierCategory.PROFESSIONAL_SERVICES, command.category());
        assertEquals(SupplierPaymentTerm.BOTH, command.paymentTerm());
        assertEquals(60, command.creditTermDays());
        assertEquals(SupplierStatus.INACTIVE, command.status());
    }

    @Test
    void reportsAllShapeErrors() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateSupplierRequest.newBuilder()
            .setCompanyId(0).setEmail("no-es-correo").setPhone("abc").setContactName("a".repeat(151)).build()));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().contains("companyId: positiveId"), exception.getMessage());
        assertTrue(exception.getMessage().contains("name: required"), exception.getMessage());
        assertTrue(exception.getMessage().contains("email: invalidEmail"), exception.getMessage());
        assertTrue(exception.getMessage().contains("phone: invalidPhone"), exception.getMessage());
        assertTrue(exception.getMessage().contains("contactName: maxCharacters(max=150)"), exception.getMessage());
    }

    @Test
    void importedRowsBelongToTheCompanyOfTheRequest() {
        var row = CreateSupplierRequest.newBuilder().setCompanyId(99).setName("Sol").build();
        var request = ImportSuppliersRequest.newBuilder().setCompanyId(10).addRows(row);
        assertEquals(10, mapper.toCommands(request.build()).get(0).companyId());

        request.addRows(row.toBuilder().clearName());
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommands(request.build()));
        assertEquals("rows[1].name: required", exception.getMessage());
    }

    @Test
    void listQueryDefaultsAndLimits() {
        var query = mapper.toQuery(com.sanigest.contract.purchasing.v1.ListSuppliersRequest.newBuilder()
            .setCompanyId(10).setQuery("  sol ").build());
        assertEquals(20, query.size());
        assertEquals("sol", query.text());
        assertNull(query.status());
        assertEquals(com.sanigest.purchasing.enums.sort.SupplierSort.NAME_ASC, query.sort());

        var exception = assertThrows(ServiceException.class, () -> mapper.toQuery(
            com.sanigest.contract.purchasing.v1.ListSuppliersRequest.newBuilder().setCompanyId(10).setSize(101)
                .setPage(-1).setQuery("a".repeat(101)).build()));
        assertTrue(exception.getMessage().contains("size: between(min=1|max=100)"), exception.getMessage());
        assertTrue(exception.getMessage().contains("page: atLeast(min=0)"), exception.getMessage());
        assertTrue(exception.getMessage().contains("text: maxCharactersExceeded(max=100)"), exception.getMessage());
    }

    @Test
    void summaryHasNoContactDetailsBeyondTheListColumns() {
        var supplier = Supplier.create(SupplierCommands.command(10, "401007551", SupplierPaymentTerm.BOTH, 30),
            UUID.randomUUID());
        var summary = mapper.toSummary(supplier, new java.math.BigDecimal("112.40"));
        assertEquals("112.40", summary.getOutstandingBalance());
        assertEquals("", mapper.toSummary(supplier, null).getOutstandingBalance());
        assertEquals("Distribuidora Sol SRL", summary.getName());
        assertEquals("401007551", summary.getTaxId());
        assertEquals("SUPPLIER_CATEGORY_MAINTENANCE", summary.getCategory().name());
        assertEquals("SUPPLIER_PAYMENT_TERM_BOTH", summary.getPaymentTerm().name());
    }

    @Test
    void unknownEnumValueIsAValidationError() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateSupplierRequest.newBuilder()
            .setCompanyId(1).setName("Sol").setCategoryValue(99).build()));
        assertTrue(exception.getMessage().startsWith("category: invalidValue"), exception.getMessage());
    }

    @Test
    void responseUsesPrefixedEnumsAndEmptyValuesForMissingData() {
        UUID actor = UUID.randomUUID();
        var cash = new com.sanigest.purchasing.dtos.command.CreateSupplierCommand(10, "Sol", null, null, null, null, null,
            SupplyType.PRODUCTS, null, SupplierPaymentTerm.CASH, null, SupplierStatus.ACTIVE, null);
        var response = mapper.toResponse(Supplier.create(cash, actor));

        assertEquals("SUPPLY_TYPE_PRODUCTS", response.getSupplyType().name());
        assertEquals("SUPPLIER_CATEGORY_UNSPECIFIED", response.getCategory().name());
        assertEquals("SUPPLIER_PAYMENT_TERM_CASH", response.getPaymentTerm().name());
        assertEquals(0, response.getCreditTermDays());
        assertEquals("", response.getTaxId());
        assertEquals(actor.toString(), response.getCreatedBy());

        var credit = mapper.toResponse(Supplier.create(
            SupplierCommands.command(10, null, SupplierPaymentTerm.CREDIT, 30), actor));
        assertEquals("SUPPLIER_CATEGORY_MAINTENANCE", credit.getCategory().name());
        assertEquals(30, credit.getCreditTermDays());
    }

    @Test
    void updateUsesTheCreateDefaultsAndValidations() {
        UUID id = UUID.randomUUID();
        var command = mapper.toCommand(UpdateSupplierRequest.newBuilder().setSupplierId(id.toString()).setVersion(4)
            .setSupplier(CreateSupplierRequest.newBuilder().setCompanyId(10).setName(" Sol ")).build());
        assertEquals(id, command.supplierId());
        assertEquals(4, command.expectedVersion());
        assertEquals(10, command.companyId());
        assertEquals("Sol", command.values().name());
        assertEquals(SupplierPaymentTerm.CASH, command.values().paymentTerm());

        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(UpdateSupplierRequest.newBuilder()
            .setSupplierId(id.toString()).setSupplier(CreateSupplierRequest.newBuilder().setCompanyId(10)).build()));
        assertEquals("name: required", exception.getMessage());
    }

    @Test
    void malformedSupplierIdIsNotFound() {
        for (String value : new String[] {"", "abc", "1-1-1-1-1", "../10"}) {
            var exception = assertThrows(ServiceException.class, () -> mapper.toSupplierId(value));
            assertEquals(ErrorCode.NOT_FOUND, exception.getCode());
        }
    }
}
