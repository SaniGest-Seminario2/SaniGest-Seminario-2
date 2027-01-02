package com.sanigest.catalog.mappers;

import com.google.protobuf.Timestamp;
import com.sanigest.catalog.entity.embeddable.UnitConversion;
import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

/** Values of the gRPC contract that several mappers read or write: quantities, ids, enums and dates. */
public final class ContractValues {

    public static final String REQUIRED = "required";
    private static final int QUANTITY_DECIMALS = 4;
    /** Up to 12 integer digits, what {@code NUMERIC(16,4)} accepts. The decimals are checked separately. */
    private static final Pattern QUANTITY = Pattern.compile("\\d{1,12}(\\.\\d{1,20})?");
    /** Up to 10 integer digits, what {@code NUMERIC(16,6)} accepts. */
    private static final Pattern FACTOR = Pattern.compile("\\d{1,10}(\\.\\d{1,20})?");
    private static final Pattern MONEY = Pattern.compile("\\d{1,13}(\\.\\d{1,2})?");
    public static final String INVALID_MONEY = "invalidMoney";
    private static final String INVALID_QUANTITY = "invalidQuantity";

    private ContractValues() {}

    /** Optional. Trailing zeros do not count as decimals: {@code 2.50000} is valid. */
    public static BigDecimal parseQuantity(String value, String field, ValidationErrors errors) {
        return value.isBlank() ? null : parseDecimal(value, QUANTITY, QUANTITY_DECIMALS, field, errors);
    }

    /** How many of a unit another one holds. Required. */
    public static BigDecimal parseFactor(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) {
            errors.reject(field, REQUIRED);
            return null;
        }
        return parseDecimal(value, FACTOR, UnitConversion.FACTOR_DECIMALS, field, errors);
    }

    private static BigDecimal parseDecimal(String value, Pattern format, int decimals, String field, ValidationErrors errors) {
        if (!format.matcher(value.strip()).matches()) {
            errors.reject(field, INVALID_QUANTITY);
            return null;
        }
        var parsed = new BigDecimal(value.strip()).stripTrailingZeros();
        if (parsed.scale() > decimals) {
            errors.reject(field, "maxDecimals(max=" + decimals + ")");
            return null;
        }
        return parsed;
    }

    public static BigDecimal requiredQuantity(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) errors.reject(field, REQUIRED);
        return parseQuantity(value, field, errors);
    }

    /** Required, never negative, with 2 decimals. */
    public static BigDecimal parseMoney(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) {
            errors.reject(field, REQUIRED);
            return null;
        }
        if (!MONEY.matcher(value.strip()).matches()) {
            errors.reject(field, INVALID_MONEY);
            return null;
        }
        return new BigDecimal(value.strip()).setScale(2);
    }

    /** Optional, {@code YYYY-MM-DD}. */
    public static LocalDate parseDate(String value, String field, ValidationErrors errors) {
        if (value.isBlank()) return null;
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException exception) {
            errors.reject(field, "invalidDate");
            return null;
        }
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
        } catch (IllegalArgumentException exception) {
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
    public static String formatQuantity(BigDecimal value) {
        return value == null ? "" : value.stripTrailingZeros().toPlainString();
    }

    /** With its 2 decimals; {@code ""} if there is none. */
    public static String formatAmount(BigDecimal value) {
        return value == null ? "" : value.setScale(2, RoundingMode.UNNECESSARY).toPlainString();
    }

    /** With at least 2 decimals: {@code 35400.00}, {@code 33.333333}. */
    public static String unitCost(BigDecimal value) {
        if (value == null) return "";
        var cost = value.stripTrailingZeros();
        return (cost.scale() < 2 ? cost.setScale(2) : cost).toPlainString();
    }

    public static String orEmpty(String value) {
        return value == null ? "" : value;
    }

    public static Timestamp toTimestamp(Instant instant) {
        return Timestamp.newBuilder().setSeconds(instant.getEpochSecond()).setNanos(instant.getNano()).build();
    }
}
