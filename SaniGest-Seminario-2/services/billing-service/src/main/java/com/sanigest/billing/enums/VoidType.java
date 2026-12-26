package com.sanigest.billing.enums;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Tipo de anulación del formato 608. Aquí solo se anulan números sin usar: faltan los códigos de la DGII para una factura ya
 * emitida (04 a 07), que en SaniGest se corrige con una nota de crédito.
 */
public enum VoidType {
    DAMAGED_PREPRINTED("01"),
    PREPRINTING_ERROR("02"),
    DEFECTIVE_PRINTING("03"),
    SEQUENCE_ERROR("08"),
    CLOSED_BUSINESS("09"),
    LOST_OR_STOLEN("10");

    private final String code;

    VoidType(String code) {
        this.code = code;
    }

    /** El de la DGII. */
    public String code() {
        return code;
    }

    public static Optional<VoidType> of(String code) {
        return Arrays.stream(values()).filter(t -> t.code.equals(code)).findFirst();
    }

    public static String codes() {
        return Arrays.stream(values()).map(VoidType::code).collect(Collectors.joining(", "));
    }
}
