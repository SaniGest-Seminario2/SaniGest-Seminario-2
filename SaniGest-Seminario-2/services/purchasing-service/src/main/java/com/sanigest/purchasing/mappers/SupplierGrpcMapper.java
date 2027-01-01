package com.sanigest.purchasing.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ImportSuppliersResponse;
import com.sanigest.contract.purchasing.v1.ListSuppliersRequest;
import com.sanigest.contract.purchasing.v1.ListSuppliersResponse;
import com.sanigest.contract.purchasing.v1.PageInfo;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.contract.purchasing.v1.SupplierSummary;
import com.sanigest.contract.purchasing.v1.UpdateSupplierRequest;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;
import com.sanigest.errors.utils.ImportRows;
import com.sanigest.paging.PageResult;
import com.sanigest.purchasing.dtos.command.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.command.UpdateSupplierCommand;
import com.sanigest.purchasing.dtos.query.SupplierQuery;
import com.sanigest.purchasing.dtos.result.ImportResult;
import com.sanigest.purchasing.dtos.view.SupplierDetail;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.category.SupplierCategory;
import com.sanigest.purchasing.enums.sort.SupplierSort;
import com.sanigest.purchasing.enums.status.SupplierStatus;
import com.sanigest.purchasing.enums.type.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.type.SupplyType;
import com.sanigest.purchasing.exceptions.SupplierErrors;
import com.sanigest.purchasing.utils.text.EmailNormalizer;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;

import static com.sanigest.validation.utils.text.TextNormalizer.blankToNull;

/**
 * Translates between the gRPC contract and the domain. It validates the <b>form</b> (Bean Validation and enums) and
 * applies the form's default values: products and services, cash and active. An {@code UNSPECIFIED} enum is "no
 * value" (in the category, "no category"); an unknown one is a validation error. A term of 0 is "no term".
 */
@Component
public class SupplierGrpcMapper {

    private final Validator validator;

    public SupplierGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public CreateSupplierCommand toCommand(CreateSupplierRequest request) {
        var errors = new ValidationErrors();
        var command = new CreateSupplierCommand(
            request.getCompanyId(),
            blankToNull(request.getName()),
            blankToNull(request.getTaxId()),
            blankToNull(request.getContactName()),
            blankToNull(request.getPhone()),
            EmailNormalizer.toCanonical(blankToNull(request.getEmail())),
            blankToNull(request.getAddress()),
            toDomain(SupplyType.class, request.getSupplyType(), "SUPPLY_TYPE_", SupplyType.BOTH, "supplyType", errors),
            toDomain(SupplierCategory.class, request.getCategory(), "SUPPLIER_CATEGORY_", null, "category", errors),
            toDomain(SupplierPaymentTerm.class, request.getPaymentTerm(), "SUPPLIER_PAYMENT_TERM_",
                SupplierPaymentTerm.CASH, "paymentTerm", errors),
            request.getCreditTermDays() == 0 ? null : request.getCreditTermDays(),
            toDomain(SupplierStatus.class, request.getStatus(), "SUPPLIER_STATUS_", SupplierStatus.ACTIVE, "status",
                errors),
            blankToNull(request.getNotes()));
        errors.validate(validator, command);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return command;
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code rows[i].campo: mensaje; ...} */
    public List<CreateSupplierCommand> toCommands(ImportSuppliersRequest request) {
        if (request.getCompanyId() <= 0) throw CommonErrors.invalidCompanyId();
        return ImportRows.map(request.getRowsList(),
            row -> toCommand(row.toBuilder().setCompanyId(request.getCompanyId()).build()));
    }

    public ImportSuppliersResponse toResponse(ImportResult result) {
        return ImportSuppliersResponse.newBuilder().setNewCount(result.newCount())
            .addAllExistingRows(result.existing()).build();
    }

    /**
     * Same fields, default values and validations as the creation.
     *
     * @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...}; NOT_FOUND if the id is not a
     * UUID
     */
    public UpdateSupplierCommand toCommand(UpdateSupplierRequest request) {
        return new UpdateSupplierCommand(toSupplierId(request.getSupplierId()), request.getVersion(),
            toCommand(request.getSupplier()));
    }

    /**
     * An id that is not a UUID identifies no supplier: NOT_FOUND, like any other nonexistent one.
     * {@code UUID.fromString} accepts abbreviated forms; the canonical 36-character form is required.
     */
    public UUID toSupplierId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value.toLowerCase(Locale.ROOT))) return id;
        } catch (IllegalArgumentException ignored) {
            // reported below
        }
        throw new ServiceException(ErrorCode.NOT_FOUND, SupplierErrors.NOT_FOUND);
    }

    /** @throws ServiceException INVALID_ARGUMENT with {@code campo: mensaje; ...} */
    public SupplierQuery toQuery(ListSuppliersRequest request) {
        var errors = new ValidationErrors();
        var query = new SupplierQuery(
            request.getCompanyId(),
            request.getPage(),
            request.getSize() == 0 ? SupplierQuery.DEFAULT_SIZE : request.getSize(),
            request.getQuery().strip(),
            toDomain(SupplierStatus.class, request.getStatus(), "SUPPLIER_STATUS_", null, "status", errors),
            toDomain(SupplierSort.class, request.getSort(), "SUPPLIER_SORT_", SupplierSort.NAME_ASC, "sort", errors));
        errors.validate(validator, query);
        if (errors.hasErrors()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, errors.details());
        }
        return query;
    }

    /** @param outstanding {@code null} if the user cannot see accounts payable */
    public SupplierSummary toSummary(Supplier supplier, BigDecimal outstanding) {
        return SupplierSummary.newBuilder()
            .setId(supplier.getId().toString())
            .setName(supplier.getName())
            .setTaxId(orEmpty(supplier.getTaxId()))
            .setContactName(orEmpty(supplier.getContactName()))
            .setPhone(orEmpty(supplier.getPhone()))
            .setCategory(toCategory(supplier))
            .setPaymentTerm(com.sanigest.contract.purchasing.v1.SupplierPaymentTerm.valueOf(
                "SUPPLIER_PAYMENT_TERM_" + supplier.getPaymentTerm().name()))
            .setStatus(com.sanigest.contract.purchasing.v1.SupplierStatus.valueOf(
                "SUPPLIER_STATUS_" + supplier.getStatus().name()))
            .setOutstandingBalance(outstanding == null ? "" : outstanding.toPlainString())
            .build();
    }

    public ListSuppliersResponse toListResponse(PageResult<SupplierSummary> page) {
        return ListSuppliersResponse.newBuilder()
            .addAllSuppliers(page.items())
            .setPage(PageInfo.newBuilder().setPage(page.page()).setSize(page.size())
                .setTotalElements(page.totalElements()).setTotalPages(page.totalPages()))
            .build();
    }

    private static com.sanigest.contract.purchasing.v1.SupplierCategory toCategory(Supplier supplier) {
        return supplier.getCategory() == null
            ? com.sanigest.contract.purchasing.v1.SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED
            : com.sanigest.contract.purchasing.v1.SupplierCategory.valueOf(
                "SUPPLIER_CATEGORY_" + supplier.getCategory().name());
    }

    public SupplierResponse toResponse(SupplierDetail detail) {
        var response = toResponse(detail.supplier());
        return detail.outstanding() == null ? response
            : response.toBuilder().setOutstandingBalance(detail.outstanding().toPlainString()).build();
    }

    public SupplierResponse toResponse(Supplier supplier) {
        var builder = SupplierResponse.newBuilder()
            .setId(supplier.getId().toString())
            .setCompanyId(supplier.getCompanyId())
            .setName(supplier.getName())
            .setTaxId(orEmpty(supplier.getTaxId()))
            .setContactName(orEmpty(supplier.getContactName()))
            .setPhone(orEmpty(supplier.getPhone()))
            .setEmail(orEmpty(supplier.getEmail()))
            .setAddress(orEmpty(supplier.getAddress()))
            .setSupplyType(com.sanigest.contract.purchasing.v1.SupplyType.valueOf(
                "SUPPLY_TYPE_" + supplier.getSupplyType().name()))
            .setCategory(toCategory(supplier))
            .setPaymentTerm(com.sanigest.contract.purchasing.v1.SupplierPaymentTerm.valueOf(
                "SUPPLIER_PAYMENT_TERM_" + supplier.getPaymentTerm().name()))
            .setCreditTermDays(supplier.getCreditTermDays() == null ? 0 : supplier.getCreditTermDays())
            .setStatus(com.sanigest.contract.purchasing.v1.SupplierStatus.valueOf(
                "SUPPLIER_STATUS_" + supplier.getStatus().name()))
            .setNotes(orEmpty(supplier.getNotes()))
            .setCreatedBy(supplier.getCreatedBy().toString())
            .setVersion(supplier.getVersion());
        if (supplier.getCreatedAt() != null) builder.setCreatedAt(toTimestamp(supplier.getCreatedAt()));
        if (supplier.getUpdatedAt() != null) builder.setUpdatedAt(toTimestamp(supplier.getUpdatedAt()));
        return builder.build();
    }

    /** The contract's enums have a prefix ({@code SUPPLY_TYPE_BOTH}); the domain's do not. */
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
