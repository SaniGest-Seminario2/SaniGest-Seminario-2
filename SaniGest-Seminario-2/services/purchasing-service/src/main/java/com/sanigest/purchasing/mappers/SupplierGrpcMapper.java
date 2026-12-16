package com.sanigest.purchasing.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.contract.purchasing.v1.CreateSupplierRequest;
import com.sanigest.contract.purchasing.v1.SupplierResponse;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;
import com.sanigest.purchasing.dtos.CreateSupplierCommand;
import com.sanigest.purchasing.entity.Supplier;
import com.sanigest.purchasing.enums.SupplierCategory;
import com.sanigest.purchasing.enums.SupplierPaymentTerm;
import com.sanigest.purchasing.enums.SupplierStatus;
import com.sanigest.purchasing.enums.SupplyType;
import com.sanigest.purchasing.utils.EmailNormalizer;
import com.sanigest.validation.ValidationErrors;

import jakarta.validation.Validator;

import java.time.Instant;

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
            .setCategory(supplier.getCategory() == null
                ? com.sanigest.contract.purchasing.v1.SupplierCategory.SUPPLIER_CATEGORY_UNSPECIFIED
                : com.sanigest.contract.purchasing.v1.SupplierCategory.valueOf(
                    "SUPPLIER_CATEGORY_" + supplier.getCategory().name()))
            .setPaymentTerm(com.sanigest.contract.purchasing.v1.SupplierPaymentTerm.valueOf(
                "SUPPLIER_PAYMENT_TERM_" + supplier.getPaymentTerm().name()))
            .setCreditTermDays(supplier.getCreditTermDays() == null ? 0 : supplier.getCreditTermDays())
            .setStatus(com.sanigest.contract.purchasing.v1.SupplierStatus.valueOf(
                "SUPPLIER_STATUS_" + supplier.getStatus().name()))
            .setNotes(orEmpty(supplier.getNotes()))
            .setCreatedBy(supplier.getCreatedBy().toString());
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
