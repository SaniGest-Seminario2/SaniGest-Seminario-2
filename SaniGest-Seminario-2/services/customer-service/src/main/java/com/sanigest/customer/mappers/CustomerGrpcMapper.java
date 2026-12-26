package com.sanigest.customer.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.customer.v1.CreateCustomerRequest;
import com.sanigest.contract.customer.v1.CustomerMatch;
import com.sanigest.contract.customer.v1.CustomerPageInfo;
import com.sanigest.contract.customer.v1.CustomerResponse;
import com.sanigest.contract.customer.v1.CustomerSummary;
import com.sanigest.contract.customer.v1.FindCustomersRequest;
import com.sanigest.contract.customer.v1.FindCustomersResponse;
import com.sanigest.contract.customer.v1.ImportCustomersRequest;
import com.sanigest.contract.customer.v1.ImportCustomersResponse;
import com.sanigest.contract.customer.v1.ListCustomersRequest;
import com.sanigest.contract.customer.v1.ListCustomersResponse;
import com.sanigest.contract.customer.v1.UpdateCustomerRequest;
import com.sanigest.customer.dtos.CustomerPage;
import com.sanigest.customer.dtos.CustomerQuery;
import com.sanigest.customer.dtos.ImportResult;
import com.sanigest.customer.dtos.UpdateCustomerCommand;
import com.sanigest.customer.enums.CustomerSort;
import com.sanigest.customer.service.CustomerService;
import com.sanigest.errors.CommonErrors;
import com.sanigest.customer.dtos.CreateCustomerCommand;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.CustomerCategory;
import com.sanigest.customer.enums.CustomerStatus;
import com.sanigest.customer.enums.CustomerType;
import com.sanigest.customer.enums.FiscalReceiptType;
import com.sanigest.customer.enums.PaymentTerm;
import com.sanigest.customer.utils.EmailNormalizer;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;

import static com.sanigest.customer.utils.Texts.blankToNull;

/**
 * Traduce entre el contrato gRPC y el dominio. Valida la <b>forma</b> (Bean Validation y enums) y aplica los valores
 * por defecto del formulario: comprobante B02, contado, categoría regular, estado activo y país República Dominicana.
 * Un enum {@code UNSPECIFIED} es "sin valor"; uno desconocido es un error de validación.
 */
@Component
public class CustomerGrpcMapper {

    private final Validator validator;

    public CustomerGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
    public CreateCustomerCommand toCommand(CreateCustomerRequest request) {
        var errors = new ValidationErrors();
        String country = blankToNull(request.getCountry());
        var command = new CreateCustomerCommand(
            request.getCompanyId(),
            toDomain(CustomerType.class, request.getCustomerType(), "CUSTOMER_TYPE_", null, "customerType", errors),
            blankToNull(request.getFullName()),
            blankToNull(request.getTaxId()),
            blankToNull(request.getPrimaryPhone()),
            EmailNormalizer.canonical(blankToNull(request.getEmail())),
            blankToNull(request.getSecondaryPhone()),
            blankToNull(request.getAddress()),
            blankToNull(request.getProvince()),
            blankToNull(request.getMunicipality()),
            country == null ? CreateCustomerCommand.DEFAULT_COUNTRY : country,
            toDomain(FiscalReceiptType.class, request.getFiscalReceiptType(), "FISCAL_RECEIPT_TYPE_",
                FiscalReceiptType.FINAL_CONSUMER, "fiscalReceiptType", errors),
            toDomain(PaymentTerm.class, request.getPaymentTerm(), "PAYMENT_TERM_", PaymentTerm.CASH, "paymentTerm",
                errors),
            toDomain(CustomerCategory.class, request.getCategory(), "CUSTOMER_CATEGORY_", CustomerCategory.REGULAR,
                "category", errors),
            toDomain(CustomerStatus.class, request.getStatus(), "CUSTOMER_STATUS_", CustomerStatus.ACTIVE, "status",
                errors),
            blankToNull(request.getNotes()));
        errors.validate(validator, command);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return command;
    }

    /** @throws ServiceException NOT_FOUND si el id no es un UUID; INVALID_ARGUMENT como en el alta */
    public UpdateCustomerCommand toCommand(UpdateCustomerRequest request) {
        return new UpdateCustomerCommand(toCustomerId(request.getCustomerId()), request.getVersion(),
            toCommand(request.getCustomer()));
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code rows[i].campo: mensaje; ...} */
    public List<CreateCustomerCommand> toCommands(ImportCustomersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return ImportRows.map(request.getRowsList(),
            row -> toCommand(row.toBuilder().setCompanyId(request.getCompanyId()).build()));
    }

    /** @throws ServiceException INVALID_ARGUMENT si pide demasiados */
    public void validate(FindCustomersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        if (request.getTaxIdsCount() > ImportRows.MAX || request.getFullNamesCount() > ImportRows.MAX) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "rows: Debe tener como máximo " + ImportRows.MAX + " elementos");
        }
    }

    public FindCustomersResponse toResponse(List<Customer> matches) {
        var response = FindCustomersResponse.newBuilder();
        matches.forEach(c -> response.addCustomers(CustomerMatch.newBuilder().setId(c.getId().toString())
            .setFullName(c.getFullName()).setTaxId(c.getTaxId() == null ? "" : c.getTaxId())));
        return response.build();
    }

    public ImportCustomersResponse toResponse(ImportResult result) {
        return ImportCustomersResponse.newBuilder().setNewCount(result.newCount())
            .addAllExistingRows(result.existing()).build();
    }

    public CustomerResponse toResponse(Customer customer) {
        var builder = CustomerResponse.newBuilder()
            .setId(customer.getId().toString())
            .setCompanyId(customer.getCompanyId())
            .setCustomerType(com.sanigest.contract.customer.v1.CustomerType.valueOf(
                "CUSTOMER_TYPE_" + customer.getCustomerType().name()))
            .setFullName(customer.getFullName())
            .setTaxId(orEmpty(customer.getTaxId()))
            .setPrimaryPhone(orEmpty(customer.getPrimaryPhone()))
            .setEmail(orEmpty(customer.getEmail()))
            .setSecondaryPhone(orEmpty(customer.getSecondaryPhone()))
            .setAddress(orEmpty(customer.getAddress()))
            .setProvince(orEmpty(customer.getProvince()))
            .setMunicipality(orEmpty(customer.getMunicipality()))
            .setCountry(customer.getCountry())
            .setFiscalReceiptType(com.sanigest.contract.customer.v1.FiscalReceiptType.valueOf(
                "FISCAL_RECEIPT_TYPE_" + customer.getFiscalReceiptType().name()))
            .setPaymentTerm(com.sanigest.contract.customer.v1.PaymentTerm.valueOf(
                "PAYMENT_TERM_" + customer.getPaymentTerm().name()))
            .setCategory(com.sanigest.contract.customer.v1.CustomerCategory.valueOf(
                "CUSTOMER_CATEGORY_" + customer.getCategory().name()))
            .setStatus(com.sanigest.contract.customer.v1.CustomerStatus.valueOf(
                "CUSTOMER_STATUS_" + customer.getStatus().name()))
            .setNotes(orEmpty(customer.getNotes()))
            .setCreatedBy(customer.getCreatedBy().toString())
            .setVersion(customer.getVersion());
        if (customer.getCreatedAt() != null) builder.setCreatedAt(timestamp(customer.getCreatedAt()));
        if (customer.getUpdatedAt() != null) builder.setUpdatedAt(timestamp(customer.getUpdatedAt()));
        return builder.build();
    }

    /**
     * Un id que no es un UUID canónico no identifica a ningún cliente: NOT_FOUND, como cualquier otro inexistente.
     */
    public UUID toCustomerId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value.toLowerCase(Locale.ROOT))) return id;
        } catch (IllegalArgumentException | NullPointerException ignored) {
            // inválido
        }
        throw new ServiceException(ErrorCode.NOT_FOUND, CustomerService.NOT_FOUND);
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
    public CustomerQuery toQuery(ListCustomersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > CustomerQuery.MAX_PAGE) {
            errors.reject("page", "Debe estar entre 0 y " + CustomerQuery.MAX_PAGE);
        }
        int size = request.getSize() == 0 ? CustomerQuery.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > CustomerQuery.MAX_SIZE) {
            errors.reject("size", "Debe estar entre 1 y " + CustomerQuery.MAX_SIZE);
        }
        String text = request.getQuery().strip();
        if (text.length() > CustomerQuery.MAX_TEXT) {
            errors.reject("query", "Debe tener como máximo " + CustomerQuery.MAX_TEXT + " caracteres");
        }
        var query = new CustomerQuery(request.getCompanyId(), request.getPage(), size, text,
            toDomain(CustomerStatus.class, request.getStatus(), "CUSTOMER_STATUS_", null, "status", errors),
            toDomain(CustomerSort.class, request.getSort(), "CUSTOMER_SORT_", CustomerSort.NAME_ASC, "sort", errors));
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return query;
    }

    public CustomerSummary toSummary(Customer customer) {
        return CustomerSummary.newBuilder()
            .setId(customer.getId().toString())
            .setCustomerType(com.sanigest.contract.customer.v1.CustomerType.valueOf(
                "CUSTOMER_TYPE_" + customer.getCustomerType().name()))
            .setFullName(customer.getFullName())
            .setTaxId(orEmpty(customer.getTaxId()))
            .setPrimaryPhone(orEmpty(customer.getPrimaryPhone()))
            .setPaymentTerm(com.sanigest.contract.customer.v1.PaymentTerm.valueOf(
                "PAYMENT_TERM_" + customer.getPaymentTerm().name()))
            .setStatus(com.sanigest.contract.customer.v1.CustomerStatus.valueOf(
                "CUSTOMER_STATUS_" + customer.getStatus().name()))
            .build();
    }

    public ListCustomersResponse toListResponse(CustomerPage<CustomerSummary> page) {
        return ListCustomersResponse.newBuilder()
            .addAllCustomers(page.items())
            .setPage(CustomerPageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    /** Los enums del contrato llevan prefijo ({@code CUSTOMER_TYPE_INDIVIDUAL}); los del dominio no. */
    private static <E extends Enum<E>> E toDomain(Class<E> type, Enum<?> proto, String prefix, E fallback,
            String field, ValidationErrors errors) {
        String name = proto.name();
        if (name.equals(prefix + "UNSPECIFIED")) return fallback;
        String value = name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        return errors.parseEnum(type, value, field);
    }

    private static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
