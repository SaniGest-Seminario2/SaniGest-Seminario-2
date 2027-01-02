package com.sanigest.validation.format;

/**
 * Dominican tax identification documents: RNC (9 digits) and national ID (11 digits), both with a check digit.
 * <p>
 * The normalized form (digits only) is always used: dashes and spaces are presentation format ({@code 1-01-00755-1},
 * {@code 001-1391820-5}) and storing them would prevent detecting duplicates.
 */
public final class DominicanTaxId {

    public static final int RNC_LENGTH = 9;
    public static final int CEDULA_LENGTH = 11;

    private static final int[] RNC_WEIGHTS = {7, 9, 8, 6, 5, 4, 3, 2};

    private DominicanTaxId() {}

    /**
     * Removes dashes and spaces. Returns {@code null} if the value is null or empty, and the text without
     * separators (which may contain other characters) otherwise, so that later validation rejects it.
     */
    public static String normalize(String value) {
        if (value == null) return null;
        String digits = value.replace("-", "").replace(" ", "").strip();
        return digits.isEmpty() ? null : digits;
    }

    /** 9-digit RNC with a modulo 11 check digit (the DGII's weights 7,9,8,6,5,4,3,2). */
    public static boolean isValidRnc(String value) {
        String rnc = normalize(value);
        if (!hasDigits(rnc, RNC_LENGTH)) return false;
        int sum = 0;
        for (int i = 0; i < RNC_WEIGHTS.length; i++) {
            sum += digitAt(rnc, i) * RNC_WEIGHTS[i];
        }
        int remainder = sum % 11;
        int expected = switch (remainder) {
            case 0 -> 2;
            case 1 -> 1;
            default -> 11 - remainder;
        };
        return digitAt(rnc, RNC_LENGTH - 1) == expected;
    }

    /** 11-digit national ID with a Luhn check digit (alternating weights 1,2 over the first 10 digits). */
    public static boolean isValidCedula(String value) {
        String cedula = normalize(value);
        if (!hasDigits(cedula, CEDULA_LENGTH)) return false;
        int sum = 0;
        for (int i = 0; i < CEDULA_LENGTH - 1; i++) {
            int product = digitAt(cedula, i) * (i % 2 == 0 ? 1 : 2);
            sum += product > 9 ? product - 9 : product;
        }
        int expected = (10 - sum % 10) % 10;
        return digitAt(cedula, CEDULA_LENGTH - 1) == expected;
    }

    /** Valid RNC or national ID, depending on the length of the normalized value. */
    public static boolean isValid(String value) {
        return isValidRnc(value) || isValidCedula(value);
    }

    private static boolean hasDigits(String value, int length) {
        if (value == null || value.length() != length) return false;
        for (int i = 0; i < length; i++) {
            char character = value.charAt(i);
            if (character < '0' || character > '9') return false;
        }
        return true;
    }

    private static int digitAt(String value, int index) {
        return value.charAt(index) - '0';
    }
}
