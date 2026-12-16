package com.sanigest.purchasing.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.SupplierCategory;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.SupplierStatus;
import com.sanigest.purchasing.enums.SupplyType;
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
        var e = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateSupplierRequest.newBuilder()
            .setCompanyId(0).setEmail("no-es-correo").setPhone("abc").setContactName("a".repeat(151)).build()));
        assertEquals(ErrorCode.INVALID_ARGUMENT, e.getCode());
        assertTrue(e.getMessage().contains("companyId: Debe ser un identificador positivo"), e.getMessage());
        assertTrue(e.getMessage().contains("name: Es obligatorio"), e.getMessage());
        assertTrue(e.getMessage().contains("email: Debe ser un correo electrónico válido"), e.getMessage());
        assertTrue(e.getMessage().contains("phone: Debe ser un teléfono válido"), e.getMessage());
        assertTrue(e.getMessage().contains("contactName: Debe tener como máximo 150 caracteres"), e.getMessage());
    }

    @Test
    void unknownEnumValueIsAValidationError() {
        var e = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateSupplierRequest.newBuilder()
            .setCompanyId(1).setName("Sol").setCategoryValue(99).build()));
        assertTrue(e.getMessage().startsWith("category: valor inválido"), e.getMessage());
    }

    @Test
    void responseUsesPrefixedEnumsAndEmptyValuesForMissingData() {
        UUID actor = UUID.randomUUID();
        var cash = new com.sanigest.purchasing.dtos.CreateSupplierCommand(10, "Sol", null, null, null, null, null,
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
}
