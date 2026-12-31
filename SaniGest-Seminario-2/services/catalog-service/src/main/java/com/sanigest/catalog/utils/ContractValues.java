package com.sanigest.catalog.utils;

import com.google.protobuf.Timestamp;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Values of the gRPC contract that several mappers read or write: quantities, ids, enums and dates. */
public final class ContractValues {

    public static final String REQUIRED = "Es obligatorio";
    private static final int QUANTITY_DECIMALS = 4;
    /** Up to 12 integer digits, what {@code NUMERIC(16,4)} accepts. The decimals are checked separately. */
    private static final Pattern QUANTITY = Pattern.compile("\\d{1,12}(\\.\\d{1,20})?");
    private static final String INVALID_QUANTITY = "Debe ser una cantidad válida, mayor o igual que 0";
    private static final String TOO_MANY_DECIMALS = "Debe tener como máximo " + QUANTITY_DECIMALS + " decimales";

    private ContractValues() {}

    /** Optional. Trailing zeros do not count as decimals: {@code 2.50000} is valid. */
    public static BigDecimal quantity(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        if (!QUANTITY.matcher(value.strip()).matches()) {
            errors.reject(field, INVALID_QUANTITY);
            return null;
        }
        var parsed = new BigDecimal(value.strip()).stripTrailingZeros();
        if (parsed.scale() > QUANTITY_DECIMALS) {
            errors.reject(field, TOO_MANY_DECIMALS);
            return null;
        }
        return parsed;
    }

    public static BigDecimal requiredQuantity(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) errors.reject(field, REQUIRED);
        return quantity(value, field, errors);
    }

    /** Required; stock the system had, which can be negative. */
    public static BigDecimal requiredStock(String value, String field, ValidationErrors errors) {
        String text = value.strip();
        if (!text.startsWith("-")) return requiredQuantity(value, field, errors);
        var parsed = requiredQuantity(text.substring(1), field, errors);
        return parsed == null ? null : parsed.negate();
    }

    /** {@code UUID.fromString} accepts abbreviated forms; the canonical 36-character form is required. */
    public static UUID parseUuid(String value) {
        try {
            UUID id = UUID.fromString(value);
            return id.toString().equals(value.toLowerCase(Locale.ROOT)) ? id : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    public static String nameOrUnspecified(Enum<?> value) {
        return value == null ? "UNSPECIFIED" : value.name();
    }

    /** The contract's enums are prefixed ({@code PRODUCT_TYPE_SERVICE}); the domain's are not. */
    public static <E extends Enum<E>> E toDomain(Class<E> type, Enum<?> proto, String prefix, E fallback,
            String field, ValidationErrors errors) {
        String name = proto.name();
        if (name.equals(prefix + "UNSPECIFIED")) return fallback;
        String value = name.startsWith(prefix) ? name.substring(prefix.length()) : name;
        return errors.parseEnum(type, value, field);
    }

    /** Without trailing zeros or scientific notation: {@code 120}, {@code 2.5}. */
    public static String quantity(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    public static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    public static Timestamp timestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
