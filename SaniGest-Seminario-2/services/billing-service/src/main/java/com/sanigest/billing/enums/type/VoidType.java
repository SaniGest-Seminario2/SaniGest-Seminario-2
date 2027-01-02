package com.sanigest.billing.enums.type;

import java.util.Arrays;
import java.util.Optional;
import java.util.stream.Collectors;

/**
 * Voiding type of the 608 format. Only unused numbers are voided here: the DGII codes for an already issued invoice (04 to
 * 07) are missing, because in SaniGest it is corrected with a credit note.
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

    /** The DGII's. */
    public String code() {
        return code;
    }

    public static Optional<VoidType> of(String code) {
        return Arrays.stream(values()).filter(voidType -> voidType.code.equals(code)).findFirst();
    }

    public static String codes() {
        return Arrays.stream(values()).map(VoidType::code).collect(Collectors.joining(", "));
    }
}
