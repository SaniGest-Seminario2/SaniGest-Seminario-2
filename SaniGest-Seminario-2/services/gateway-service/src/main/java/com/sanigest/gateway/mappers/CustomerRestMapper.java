package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.customer.v1.CustomerCategory;
import com.sanigest.contract.customer.v1.CustomerResponse;
import com.sanigest.contract.customer.v1.CustomerSort;
import com.sanigest.contract.customer.v1.CustomerSummary;
import com.sanigest.contract.customer.v1.ListCustomersResponse;
import com.sanigest.contract.customer.v1.CustomerStatus;
import com.sanigest.contract.customer.v1.CustomerType;
import com.sanigest.contract.customer.v1.FiscalReceiptType;
import com.sanigest.contract.customer.v1.PaymentTerm;
import com.sanigest.gateway.dtos.CustomerBody;
import com.sanigest.gateway.dtos.CustomerListItemBody;
import com.sanigest.gateway.dtos.PageBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * Traducción REST ↔ gRPC de clientes. En REST los enums van sin prefijo ({@code INDIVIDUAL}); en el contrato, con él
 * ({@code CUSTOMER_TYPE_INDIVIDUAL}). Un valor desconocido en la respuesta indica contratos desalineados (INTERNAL).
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

    /** {@code name,asc} (por defecto) o {@code createdAt,desc}. */
    public static CustomerSort parseSort(String value) {
        return switch (value) {
            case "name,asc" -> CustomerSort.CUSTOMER_SORT_NAME_ASC;
            case "createdAt,desc" -> CustomerSort.CUSTOMER_SORT_CREATED_AT_DESC;
            default -> null;
        };
    }

    /** {@code outstandingBalance} siempre {@code null}: ver {@code CustomerListItemBody}. */
    public static PageBody<CustomerListItemBody> customers(ListCustomersResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getCustomersList().stream().map(CustomerRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static CustomerListItemBody listItem(CustomerSummary s) {
        return new CustomerListItemBody(
            s.getId(),
            domainName(s.getCustomerType(), CUSTOMER_TYPE),
            s.getFullName(),
            emptyToNull(s.getTaxId()),
            emptyToNull(s.getPrimaryPhone()),
            domainName(s.getPaymentTerm(), PAYMENT_TERM),
            domainName(s.getStatus(), STATUS),
            null);
    }

    public static CustomerBody customer(CustomerResponse r) {
        return new CustomerBody(
            r.getId(),
            r.getCompanyId(),
            domainName(r.getCustomerType(), CUSTOMER_TYPE),
            r.getFullName(),
            emptyToNull(r.getTaxId()),
            emptyToNull(r.getPrimaryPhone()),
            emptyToNull(r.getEmail()),
            emptyToNull(r.getSecondaryPhone()),
            emptyToNull(r.getAddress()),
            emptyToNull(r.getProvince()),
            emptyToNull(r.getMunicipality()),
            r.getCountry(),
            domainName(r.getFiscalReceiptType(), FISCAL_RECEIPT_TYPE),
            domainName(r.getPaymentTerm(), PAYMENT_TERM),
            domainName(r.getCategory(), CATEGORY),
            domainName(r.getStatus(), STATUS),
            emptyToNull(r.getNotes()),
            r.getCreatedBy(),
            r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null,
            r.getVersion());
    }

    private static <E extends Enum<E>> E parse(String value, String prefix, Class<E> type, E unspecified) {
        if (value == null || value.isBlank() || !value.equals(value.toUpperCase(Locale.ROOT))) {
            return null;
        }
        try {
            E parsed = Enum.valueOf(type, prefix + value);
            return parsed == unspecified ? null : parsed;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static String domainName(Enum<?> value, String prefix) {
        String name = value.name();
        if (!name.startsWith(prefix) || name.equals(prefix + "UNSPECIFIED")) {
            throw unexpected();
        }
        return name.substring(prefix.length());
    }

    private static String emptyToNull(String value) {
        return value == null || value.isEmpty() ? null : value;
    }

    private static Instant instant(Timestamp t) {
        return Instant.ofEpochSecond(t.getSeconds(), t.getNanos());
    }

    private static StatusRuntimeException unexpected() {
        return Status.INTERNAL.withDescription("Respuesta de Customer Service no reconocida").asRuntimeException();
    }
}
