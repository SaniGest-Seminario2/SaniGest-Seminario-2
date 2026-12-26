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
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ImportRows;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.dtos.ImportResult;
import com.sanigest.purchasing.dtos.PageResult;
import com.sanigest.purchasing.dtos.SupplierDetail;
import com.sanigest.purchasing.dtos.SupplierQuery;
import com.sanigest.purchasing.dtos.UpdateSupplierCommand;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.SupplierCategory;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.SupplierSort;
import com.sanigest.purchasing.enums.SupplierStatus;
import com.sanigest.purchasing.enums.SupplyType;
import com.sanigest.purchasing.service.SupplierService;
import com.sanigest.purchasing.utils.EmailNormalizer;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.stereotype.Component;

import static com.sanigest.purchasing.utils.Texts.blankToNull;

/**
 * Traduce entre el contrato gRPC y el dominio. Valida la <b>forma</b> (Bean Validation y enums) y aplica los valores
 * por defecto del formulario: productos y servicios, contado y activo. Un enum {@code UNSPECIFIED} es "sin valor"
 * (en la categoría, "sin categoría"); uno desconocido es un error de validación. Un plazo 0 es "sin plazo".
 */
@Component
public class SupplierGrpcMapper {

    private final Validator validator;

    public SupplierGrpcMapper(Validator validator) {
        this.validator = validator;
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
    public CreateSupplierCommand toCommand(CreateSupplierRequest request) {
        var errors = new ValidationErrors();
        var command = new CreateSupplierCommand(
            request.getCompanyId(),
            blankToNull(request.getName()),
            blankToNull(request.getTaxId()),
            blankToNull(request.getContactName()),
            blankToNull(request.getPhone()),
            EmailNormalizer.canonical(blankToNull(request.getEmail())),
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

    /** @throws ServiceException INVALID_ARGUMENT con {@code rows[i].campo: mensaje; ...} */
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
     * Mismos campos, valores por defecto y validaciones que el alta.
     *
     * @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...}; NOT_FOUND si el id no es un UUID
     */
    public UpdateSupplierCommand toCommand(UpdateSupplierRequest request) {
        return new UpdateSupplierCommand(toSupplierId(request.getSupplierId()), request.getVersion(),
            toCommand(request.getSupplier()));
    }

    /**
     * Un id que no es un UUID no identifica a ningún proveedor: NOT_FOUND, como cualquier otro inexistente.
     * {@code UUID.fromString} acepta formas abreviadas; se exige la forma canónica de 36 caracteres.
     */
    public UUID toSupplierId(String value) {
        try {
            UUID id = UUID.fromString(value);
            if (id.toString().equals(value.toLowerCase(Locale.ROOT))) return id;
        } catch (IllegalArgumentException ignored) {
            // se informa abajo
        }
        throw new ServiceException(ErrorCode.NOT_FOUND, SupplierService.NOT_FOUND);
    }

    /** @throws ServiceException INVALID_ARGUMENT con {@code campo: mensaje; ...} */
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

    /** @param outstanding {@code null} si el usuario no puede ver cuentas por pagar */
    public SupplierSummary toSummary(Supplier supplier, BigDecimal outstanding) {
        return SupplierSummary.newBuilder()
            .setId(supplier.getId().toString())
            .setName(supplier.getName())
            .setTaxId(orEmpty(supplier.getTaxId()))
            .setContactName(orEmpty(supplier.getContactName()))
            .setPhone(orEmpty(supplier.getPhone()))
            .setCategory(category(supplier))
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

    private static com.sanigest.contract.purchasing.v1.SupplierCategory category(Supplier supplier) {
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
            .setCategory(category(supplier))
            .setPaymentTerm(com.sanigest.contract.purchasing.v1.SupplierPaymentTerm.valueOf(
                "SUPPLIER_PAYMENT_TERM_" + supplier.getPaymentTerm().name()))
            .setCreditTermDays(supplier.getCreditTermDays() == null ? 0 : supplier.getCreditTermDays())
            .setStatus(com.sanigest.contract.purchasing.v1.SupplierStatus.valueOf(
                "SUPPLIER_STATUS_" + supplier.getStatus().name()))
            .setNotes(orEmpty(supplier.getNotes()))
            .setCreatedBy(supplier.getCreatedBy().toString())
            .setVersion(supplier.getVersion());
        if (supplier.getCreatedAt() != null) builder.setCreatedAt(timestamp(supplier.getCreatedAt()));
        if (supplier.getUpdatedAt() != null) builder.setUpdatedAt(timestamp(supplier.getUpdatedAt()));
        return builder.build();
    }

    /** Los enums del contrato llevan prefijo ({@code SUPPLY_TYPE_BOTH}); los del dominio no. */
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
