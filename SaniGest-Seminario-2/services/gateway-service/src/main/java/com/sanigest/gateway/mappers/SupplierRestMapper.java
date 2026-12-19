package com.sanigest.gateway.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.ListSuppliersResponse;
import com.sanigest.contract.purchasing.v1.SupplierCategory;
import com.sanigest.contract.purchasing.v1.SupplierPaymentTerm;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.contract.purchasing.v1.SupplierSort;
import com.sanigest.contract.purchasing.v1.SupplierStatus;
import com.sanigest.contract.purchasing.v1.SupplierSummary;
import com.sanigest.contract.purchasing.v1.SupplyType;
import com.sanigest.gateway.dtos.PageBody;
import com.sanigest.gateway.dtos.SupplierBody;
import com.sanigest.gateway.dtos.SupplierDetailBody;
import com.sanigest.gateway.dtos.SupplierListItemBody;

import io.grpc.Status;
import io.grpc.StatusRuntimeException;

import java.time.Instant;
import java.util.Locale;

/**
 * Traducción REST ↔ gRPC de proveedores. En REST los enums van sin prefijo ({@code BOTH}); en el contrato, con él
 * ({@code SUPPLY_TYPE_BOTH}). Un valor desconocido en la respuesta indica contratos desalineados (INTERNAL).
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

    /** Orden REST ({@code campo,dirección}) → contrato. Solo se admiten las combinaciones indexadas. */
    public static SupplierSort parseSort(String value) {
        return switch (value) {
            case "name,asc" -> SupplierSort.SUPPLIER_SORT_NAME_ASC;
            case "createdAt,desc" -> SupplierSort.SUPPLIER_SORT_CREATED_AT_DESC;
            default -> null;
        };
    }

    public static PageBody<SupplierListItemBody> suppliers(ListSuppliersResponse r) {
        var page = r.getPage();
        return new PageBody<>(r.getSuppliersList().stream().map(SupplierRestMapper::listItem).toList(),
            page.getPage(), page.getSize(), page.getTotalElements(), page.getTotalPages());
    }

    private static SupplierListItemBody listItem(SupplierSummary s) {
        return new SupplierListItemBody(
            s.getId(),
            s.getName(),
            emptyToNull(s.getTaxId()),
            emptyToNull(s.getContactName()),
            emptyToNull(s.getPhone()),
            s.getCategory() == SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED ? null : domainName(s.getCategory(), CATEGORY),
            domainName(s.getPaymentTerm(), PAYMENT_TERM),
            domainName(s.getStatus(), STATUS),
            // El saldo pendiente pertenece a Cuentas por pagar (finance-service), que aún no existe.
            null);
    }

    public static SupplierDetailBody detail(SupplierResponse r) {
        // Saldo pendiente: ver listItem.
        return new SupplierDetailBody(supplier(r), r.getVersion(), null);
    }

    public static SupplierBody supplier(SupplierResponse r) {
        return new SupplierBody(
            r.getId(),
            r.getCompanyId(),
            r.getName(),
            emptyToNull(r.getTaxId()),
            emptyToNull(r.getContactName()),
            emptyToNull(r.getPhone()),
            emptyToNull(r.getEmail()),
            emptyToNull(r.getAddress()),
            domainName(r.getSupplyType(), SUPPLY_TYPE),
            // La categoría es opcional: UNSPECIFIED significa "sin categoría", no un contrato desalineado.
            r.getCategory() == SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED ? null : domainName(r.getCategory(), CATEGORY),
            domainName(r.getPaymentTerm(), PAYMENT_TERM),
            r.getCreditTermDays() == 0 ? null : r.getCreditTermDays(),
            domainName(r.getStatus(), STATUS),
            emptyToNull(r.getNotes()),
            r.getCreatedBy(),
            r.hasCreatedAt() ? instant(r.getCreatedAt()) : null,
            r.hasUpdatedAt() ? instant(r.getUpdatedAt()) : null);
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
        return Status.INTERNAL.withDescription("Respuesta de Purchasing Service no reconocida").asRuntimeException();
    }
}
