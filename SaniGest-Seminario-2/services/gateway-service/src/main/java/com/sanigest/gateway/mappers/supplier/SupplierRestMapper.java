package com.sanigest.gateway.mappers.supplier;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.ListSuppliersResponse;
import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.contract.purchasing.v1.SupplierSort;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.contract.purchasing.v1.SupplierSummary;
import com.sanigest.contract.purchasing.v1.SupplyType;
import com.sanigest.gateway.dtos.common.PageBody;
import com.sanigest.gateway.dtos.supplier.SupplierBody;
import com.sanigest.gateway.dtos.supplier.SupplierDetailBody;
import com.sanigest.gateway.dtos.supplier.SupplierListItemBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * REST ↔ gRPC translation of suppliers. In REST enums have no prefix ({@code BOTH}); in the contract, they do
 * ({@code SUPPLY_TYPE_BOTH}). An unknown value in the response means misaligned contracts (INTERNAL).
 */
public final class SupplierRestMapper {

    public static final String SUPPLY_TYPES = "PRODUCTS, SERVICES, BOTH";
    public static final String CATEGORIES = "MATERIALS_AND_SUPPLIES, TECHNOLOGY_EQUIPMENT, MERCHANDISE, "
        + "FOOD_AND_BEVERAGES, MAINTENANCE, PROFESSIONAL_SERVICES, OTHER";
    public static final String PAYMENT_TERMS = "CASH, CREDIT, BOTH";
    public static final String STATUSES = "ACTIVE, INACTIVE";
    public static final String SORTS = "name,asc, createdAt,desc";

    private static final String SUPPLY_TYPE = "SUPPLY_TYPE_";
    private static final String CATEGORY = "SUPPLIER_CATEGORY_";
    private static final String PAYMENT_TERM = "SUPPLIER_PAYMENT_TERM_";
    private static final String STATUS = "SUPPLIER_STATUS_";

    private SupplierRestMapper() {}

    public static SupplyType parseSupplyType(String value) {
        return parse(value, SUPPLY_TYPE, SupplyType.class, SupplyType.SUPPLY_TYPE_UNSPECIFIED);
    }

    public static SupplierCategory parseCategory(String value) {
        return parse(value, CATEGORY, SupplierCategory.class, SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED);
    }

    public static SupplierPaymentTerm parsePaymentTerm(String value) {
        return parse(value, PAYMENT_TERM, SupplierPaymentTerm.class,
            SupplierPaymentTerm.SUPPLIER_PAYMENT_TERM_UNSPECIFIED);
    }

    public static SupplierStatus parseStatus(String value) {
        return parse(value, STATUS, SupplierStatus.class, SupplierStatus.SUPPLIER_STATUS_UNSPECIFIED);
    }

    /** REST order ({@code field,direction}) → contract. Only the indexed combinations are accepted. */
    public static SupplierSort parseSort(String value) {
        return switch (value) {
            case "name,asc" -> SupplierSort.SUPPLIER_SORT_NAME_ASC;
            case "createdAt,desc" -> SupplierSort.SUPPLIER_SORT_CREATED_AT_DESC;
            default -> null;
        };
    }

    public static PageBody<SupplierListItemBody> toSuppliers(ListSuppliersResponse response) {
        var page = response.getPage();
        return new PageBody<>(response.getSuppliersList().stream().map(SupplierRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static SupplierListItemBody listItem(SupplierSummary supplierSummary) {
        return new SupplierListItemBody(
            supplierSummary.getId(),
            supplierSummary.getName(),
            emptyToNull(supplierSummary.getTaxId()),
            emptyToNull(supplierSummary.getContactName()),
            emptyToNull(supplierSummary.getPhone()),
            supplierSummary.getCategory() == SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED ? null
            : domainName(supplierSummary.getCategory(), CATEGORY),
            domainName(supplierSummary.getPaymentTerm(), PAYMENT_TERM),
            domainName(supplierSummary.getStatus(), STATUS),
            // Empty ⇒ the user cannot see accounts payable.
            emptyToNull(supplierSummary.getOutstandingBalance()));
    }

    public static SupplierDetailBody toDetail(SupplierResponse response) {
        return new SupplierDetailBody(toSupplier(response), response.getVersion(),
            emptyToNull(response.getOutstandingBalance()));
    }

    public static SupplierBody toSupplier(SupplierResponse response) {
        return new SupplierBody(
            response.getId(),
            response.getCompanyId(),
            response.getName(),
            emptyToNull(response.getTaxId()),
            emptyToNull(response.getContactName()),
            emptyToNull(response.getPhone()),
            emptyToNull(response.getEmail()),
            emptyToNull(response.getAddress()),
            domainName(response.getSupplyType(), SUPPLY_TYPE),
            // The category is optional: UNSPECIFIED means "no category", not a misaligned contract.
            response.getCategory() == SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED ? null
                : domainName(response.getCategory(), CATEGORY),
            domainName(response.getPaymentTerm(), PAYMENT_TERM),
            response.getCreditTermDays() == 0 ? null : response.getCreditTermDays(),
            domainName(response.getStatus(), STATUS),
            emptyToNull(response.getNotes()),
            response.getCreatedBy(),
            response.hasCreatedAt() ? toInstant(response.getCreatedAt()) : null,
            response.hasUpdatedAt() ? toInstant(response.getUpdatedAt()) : null);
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
        return Status.INTERNAL.withDescription("Unrecognized response from Purchasing Service").asRuntimeException();
    }
}
