package com.sanigest.customer.mappers;

import static org.junit.jupiter.api.Assertions.*;

import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.category.CustomerCategory;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.enums.type.FiscalReceiptType;
import com.sanigest.customer.enums.type.PaymentTerm;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import jakarta.validation.Validation;

import java.util.UUID;

import org.junit.jupiter.api.Test;

class CustomerGrpcMapperTest {

    private final CustomerGrpcMapper mapper =
        new CustomerGrpcMapper(Validation.buildDefaultValidatorFactory().getValidator());

    @Test
    void appliesFormDefaultsAndNormalizesOptionalTexts() {
        var command = mapper.toCommand(CreateCustomerRequest.newBuilder()
            .setCompanyId(10).setCustomerType(CustomerType.CUSTOMER_TYPE_INDIVIDUAL)
            .setFullName("  Juan Pérez ").setEmail(" Juan@Example.COM ").setProvince("   ").build());

        assertEquals("Juan Pérez", command.fullName());
        assertEquals("juan@example.com", command.email());
        assertNull(command.province());
        assertEquals("DO", command.country());
        assertEquals(FiscalReceiptType.FINAL_CONSUMER, command.fiscalReceiptType());
        assertEquals(PaymentTerm.CASH, command.paymentTerm());
        assertEquals(CustomerCategory.REGULAR, command.category());
        assertEquals(CustomerStatus.ACTIVE, command.status());
    }

    @Test
    void reportsAllShapeErrors() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateCustomerRequest.newBuilder()
            .setCompanyId(0).setEmail("no-es-correo").setPrimaryPhone("abc").build()));
        assertEquals(ErrorCode.INVALID_ARGUMENT, exception.getCode());
        assertTrue(exception.getMessage().contains("companyId: positiveId"), exception.getMessage());
        assertTrue(exception.getMessage().contains("customerType: required"), exception.getMessage());
        assertTrue(exception.getMessage().contains("fullName: required"), exception.getMessage());
        assertTrue(exception.getMessage().contains("email: invalidEmail"), exception.getMessage());
        assertTrue(exception.getMessage().contains("primaryPhone: invalidPhone"), exception.getMessage());
    }

    @Test
    void theCountryIsAnIsoCode() {
        var request = CreateCustomerRequest.newBuilder().setCompanyId(1)
            .setCustomerType(CustomerType.CUSTOMER_TYPE_INDIVIDUAL).setFullName("Juan");
        assertEquals("US", mapper.toCommand(request.setCountry(" US ").build()).country());
        for (String country : new String[] {"República Dominicana", "do", "XX", "USA"}) {
            var exception = assertThrows(ServiceException.class,
                () -> mapper.toCommand(request.setCountry(country).build()));
            assertEquals("country: valueNotAllowed", exception.getMessage());
        }
    }

    @Test
    void acceptsCommonDominicanPhoneFormats() {
        for (String phone : new String[] {"809-555-1234", "(829) 555-9876", "+1 849 555 0000", "8095551234"}) {
            var command = mapper.toCommand(CreateCustomerRequest.newBuilder().setCompanyId(1)
                .setCustomerType(CustomerType.CUSTOMER_TYPE_INDIVIDUAL).setFullName("Juan")
                .setPrimaryPhone(phone).setSecondaryPhone(phone).build());
            assertEquals(phone, command.primaryPhone());
        }
    }

    @Test
    void unknownEnumValueIsAValidationError() {
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommand(CreateCustomerRequest.newBuilder()
            .setCompanyId(1).setCustomerTypeValue(99).setFullName("Juan").build()));
        assertTrue(exception.getMessage().startsWith("customerType: invalidValue"), exception.getMessage());
    }

    @Test
    void importedRowsBelongToTheCompanyOfTheRequest() {
        var row = CreateCustomerRequest.newBuilder().setCompanyId(99)
            .setCustomerType(CustomerType.CUSTOMER_TYPE_INDIVIDUAL).setFullName("Juan").build();
        var request = com.sanigest.contract.customer.v1.ImportCustomersRequest.newBuilder().setCompanyId(10)
            .addRows(row);
        assertEquals(10, mapper.toCommands(request.build()).get(0).companyId());

        request.addRows(row.toBuilder().clearFullName());
        var exception = assertThrows(ServiceException.class, () -> mapper.toCommands(request.build()));
        assertEquals("rows[1].fullName: required", exception.getMessage());
    }

    @Test
    void responseUsesPrefixedEnumsAndEmptyStringsForMissingValues() {
        var command = new CreateCustomerCommand(10, com.sanigest.customer.enums.type.CustomerType.LEGAL_ENTITY,
            "Distribuidora SRL", "401007551", null, null, null, null, null, null, "República Dominicana",
            FiscalReceiptType.TAX_CREDIT, PaymentTerm.BOTH, CustomerCategory.CORPORATE, CustomerStatus.INACTIVE, null);
        UUID actor = UUID.randomUUID();
        var response = mapper.toResponse(Customer.create(command, actor));

        assertEquals(CustomerType.CUSTOMER_TYPE_LEGAL_ENTITY, response.getCustomerType());
        assertEquals("FISCAL_RECEIPT_TYPE_TAX_CREDIT", response.getFiscalReceiptType().name());
        assertEquals("PAYMENT_TERM_BOTH", response.getPaymentTerm().name());
        assertEquals("CUSTOMER_CATEGORY_CORPORATE", response.getCategory().name());
        assertEquals("CUSTOMER_STATUS_INACTIVE", response.getStatus().name());
        assertEquals("", response.getEmail());
        assertEquals(actor.toString(), response.getCreatedBy());
    }
}
