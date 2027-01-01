package com.sanigest.gateway.mappers.customer;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerResponse;
import com.sanigest.contract.customer.v1.CustomerSort;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerSummary;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.FiscalReceiptType;
import com.sanigest.contract.customer.v1.ListCustomersResponse;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.customer.CustomerBody;
import com.sanigest.gateway.dtos.customer.CustomerListItemBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of customers. In REST enums have no prefix ({@code INDIVIDUAL}); in the contract, they do
 * ({@code CUSTOMER_TYPE_INDIVIDUAL}). An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class CustomerRestMapper {

    public static final String CUSTOMER_TYPES = "INDIVIDUAL, LEGAL_ENTITY";
    public static final String FISCAL_RECEIPT_TYPES = "FINAL_CONSUMER, TAX_CREDIT, SPECIAL_REGIME, GOVERNMENTAL";
    public static final String PAYMENT_TERMS = "CASH, CREDIT, BOTH";
    public static final String CATEGORIES = "REGULAR, FREQUENT, WHOLESALE, CORPORATE";
    public static final String STATUSES = "ACTIVE, INACTIVE";
    public static final String SORTS = "name,asc, createdAt,desc";

    private static final String CUSTOMER_TYPE = "CUSTOMER_TYPE_";
    private static final String FISCAL_RECEIPT_TYPE = "FISCAL_RECEIPT_TYPE_";
    private static final String PAYMENT_TERM = "PAYMENT_TERM_";
    private static final String CATEGORY = "CUSTOMER_CATEGORY_";
    private static final String STATUS = "CUSTOMER_STATUS_";

    private CustomerRestMapper() {}

    public static CustomerType parseCustomerType(String value) {
        return parse(value, CUSTOMER_TYPE, CustomerType.class, CustomerType.CUSTOMER_TYPE_UNSPECIFIED);
    }

    public static FiscalReceiptType parseFiscalReceiptType(String value) {
        return parse(value, FISCAL_RECEIPT_TYPE, FiscalReceiptType.class,
            FiscalReceiptType.FISCAL_RECEIPT_TYPE_UNSPECIFIED);
    }

    public static PaymentTerm parsePaymentTerm(String value) {
        return parse(value, PAYMENT_TERM, PaymentTerm.class, PaymentTerm.PAYMENT_TERM_UNSPECIFIED);
    }

    public static CustomerCategory parseCategory(String value) {
        return parse(value, CATEGORY, CustomerCategory.class, CustomerCategory.CUSTOMER_CATEGORY_UNSPECIFIED);
    }

    public static CustomerStatus parseStatus(String value) {
        return parse(value, STATUS, CustomerStatus.class, CustomerStatus.CUSTOMER_STATUS_UNSPECIFIED);
    }

    /** {@code name,asc} (default) or {@code createdAt,desc}. */
    public static CustomerSort parseSort(String value) {
        return switch (value) {
            case "name,asc" -> CustomerSort.CUSTOMER_SORT_NAME_ASC;
            case "createdAt,desc" -> CustomerSort.CUSTOMER_SORT_CREATED_AT_DESC;
            default -> null;
        };
    }

    /** {@code outstandingBalance} always {@code null}: see {@code CustomerListItemBody}. */
    public static PageBody<CustomerListItemBody> toCustomers(ListCustomersResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getCustomersList().stream().map(CustomerRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static CustomerListItemBody listItem(CustomerSummary customerSummary) {
        return new CustomerListItemBody(
            customerSummary.getId(),
            domainName(customerSummary.getCustomerType(), CUSTOMER_TYPE),
            customerSummary.getFullName(),
            emptyToNull(customerSummary.getTaxId()),
            emptyToNull(customerSummary.getPrimaryPhone()),
            domainName(customerSummary.getPaymentTerm(), PAYMENT_TERM),
            domainName(customerSummary.getStatus(), STATUS),
            null);
    }

    public static CustomerBody toCustomer(CustomerResponse response) {
        return new CustomerBody(
            response.getId(),
            response.getCompanyId(),
            domainName(response.getCustomerType(), CUSTOMER_TYPE),
            response.getFullName(),
            emptyToNull(response.getTaxId()),
            emptyToNull(response.getPrimaryPhone()),
            emptyToNull(response.getEmail()),
            emptyToNull(response.getSecondaryPhone()),
            emptyToNull(response.getAddress()),
            emptyToNull(response.getProvince()),
            emptyToNull(response.getMunicipality()),
            response.getCountry(),
            domainName(response.getFiscalReceiptType(), FISCAL_RECEIPT_TYPE),
            domainName(response.getPaymentTerm(), PAYMENT_TERM),
            domainName(response.getCategory(), CATEGORY),
            domainName(response.getStatus(), STATUS),
            emptyToNull(response.getNotes()),
            response.getCreatedBy(),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            response.hasUpdatedAt() ? toInstant(response.getUpdatedAt()) : null,
            response.getVersion());
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException exception) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw unexpectedResponse();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant toInstant(Timestamp expiresAt) {
        return Instant.ofEpochSecond(expiresAt.getSeconds(), expiresAt.getNanos());
    }

    private static StatusRuntimeException unexpectedResponse() {
        return Status.INTERNAL.withDescription("Unrecognized response from Customer Service").asRuntimeException();
    }
}
