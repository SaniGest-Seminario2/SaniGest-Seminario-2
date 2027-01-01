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
import com.sanigest.customer.dtos.command.CreateCustomerCommand;
import com.sanigest.customer.dtos.command.UpdateCustomerCommand;
import com.sanigest.customer.dtos.page.CustomerPage;
import com.sanigest.customer.dtos.query.CustomerQuery;
import com.sanigest.customer.dtos.result.ImportResult;
import com.sanigest.customer.entity.Customer;
import com.sanigest.customer.enums.category.CustomerCategory;
import com.sanigest.customer.enums.sort.CustomerSort;
import com.sanigest.customer.enums.status.CustomerStatus;
import com.sanigest.customer.enums.type.CustomerType;
import com.sanigest.customer.enums.type.FiscalReceiptType;
import com.sanigest.customer.enums.type.PaymentTerm;
import com.sanigest.customer.exceptions.CustomerErrors;
import com.sanigest.customer.utils.text.EmailNormalizer;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

/**
 * Translates between the gRPC contract and the domain. It validates the <b>form</b> (Bean Validation and enums) and
 * applies the form's default values: receipt B02, cash, regular category, active status and country Dominican
 * Republic.
 * An {@code UNSPECIFIED} enum is "no value"; an unknown one is a validation error.
 */
@Component
public class CustomerGrpcMapper {

    private static final Set<String> COUNTRIES = Set.of(Locale.getISOCountries());

    private final Validator validator;

    public CustomerGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public CreateCustomerCommand toCommand(CreateCustomerRequest request) {
        var errors = new ValidationErrors();
        String country = blankToNull(request.getCountry());
        if (country != null && !COUNTRIES.contains(country)) errors.reject("country", "valueNotAllowed");
        var command = new CreateCustomerCommand(
            request.getCompanyId(),
            toDomain(CustomerType.class, request.getCustomerType(), "CUSTOMER_TYPE_", null, "customerType", errors),
            blankToNull(request.getFullName()),
            blankToNull(request.getTaxId()),
            blankToNull(request.getPrimaryPhone()),
            EmailNormalizer.toCanonical(blankToNull(request.getEmail())),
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

    /** @throws ServiceException NOT_FOUND if the id is not a UUID; INVALID_ARGUMENT as in creation */
    public UpdateCustomerCommand toCommand(UpdateCustomerRequest request) {
        return new UpdateCustomerCommand(toCustomerId(request.getCustomerId()), request.getVersion(),
            toCommand(request.getCustomer()));
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code rows[i].campo: mensaje; ...} */
    public List<CreateCustomerCommand> toCommands(ImportCustomersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return ImportRows.map(request.getRowsList(),
            row -> toCommand(row.toBuilder().setCompanyId(request.getCompanyId()).build()));
    }

    /** @throws ServiceException INVALID_ARGUMENT if it asks for too many */
    public void validate(FindCustomersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        if (request.getTaxIdsCount() > ImportRows.MAX || request.getFullNamesCount() > ImportRows.MAX) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "rows: maxItems(max=" + ImportRows.MAX + ")");
        }
    }

    public FindCustomersResponse toResponse(List<Customer> matches) {
        var response = FindCustomersResponse.newBuilder();
        matches.forEach(customer -> response.addCustomers(CustomerMatch.newBuilder().setId(customer.getId().toString())
            .setFullName(customer.getFullName()).setTaxId(customer.getTaxId() == null ? "" : customer.getTaxId())));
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
        if (customer.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(customer.getCreatedAt()));
        if (customer.getUpdatedAt() != null) builder.setUpdatedAt(toTimestamp(customer.getUpdatedAt()));
        return builder.build();
    }

    /**
     * An id that is not a canonical UUID does not identify any customer: NOT_FOUND, like any other nonexistent
     * one.
     */
    public UUID toCustomerId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value.toLowerCase(Locale.ROOT))) return id;
        } catch (IllegalArgumentException | NullPointerException ignored) {
            // invalid
        }
        throw new ServiceException(ErrorCode.NOT_FOUND, CustomerErrors.NOT_FOUND);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public CustomerQuery toQuery(ListCustomersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        var errors = new ValidationErrors();
        if (request.getPage() < 0 || request.getPage() > CustomerQuery.MAX_PAGE) {
            errors.reject("page", "between(min=0|max=" + CustomerQuery.MAX_PAGE + ")");
        }
        int size = request.getSize() == 0 ? CustomerQuery.DEFAULT_SIZE : request.getSize();
        if (size < 1 || size > CustomerQuery.MAX_SIZE) {
            errors.reject("size", "between(min=1|max=" + CustomerQuery.MAX_SIZE + ")");
        }
        String text = request.getQuery().strip();
        if (text.length() > CustomerQuery.MAX_TEXT) {
            errors.reject("query", "maxCharacters(max=" + CustomerQuery.MAX_TEXT + ")");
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

    /** The contract's enums are prefixed ({@code CUSTOMER_TYPE_INDIVIDUAL}); the domain's are not. */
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

    private static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
