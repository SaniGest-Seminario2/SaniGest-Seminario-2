package com.sanigest.validation;

/**
 * Documentos de identificación fiscal dominicanos: RNC (9 dígitos) y cédula (11 dígitos), ambos con dígito verificador.
 * <p>
 * Se trabaja siempre con la forma normalizada (solo dígitos): los guiones y espacios son formato de presentación
 * ({@code 1-01-00755-1}, {@code 001-1391820-5}) y guardarlos impediría detectar duplicados.
 */
public final class DominicanTaxId {

    public static final int RNC_LENGTH = 9;
    public static final int CEDULA_LENGTH = 11;

    private static final int[] RNC_WEIGHTS = {7, 9, 8, 6, 5, 4, 3, 2};

    private DominicanTaxId() {}

    /**
     * Quita guiones y espacios. Devuelve {@code null} si el valor es nulo o vacío, y el texto sin separadores (que
     * puede contener otros caracteres) en otro caso, para que la validación posterior lo rechace.
     */
    public static String normalize(String value) {
        if (value == null) return null;
        String digits = value.replace("-", "").replace(" ", "").strip();
        return digits.isEmpty() ? null : digits;
    }

    /** RNC de 9 dígitos con dígito verificador módulo 11 (pesos 7,9,8,6,5,4,3,2 de la DGII). */
    public static boolean isValidRnc(String value) {
        String rnc = normalize(value);
        if (!hasDigits(rnc, RNC_LENGTH)) return false;
        int sum = 0;
        for (int i = 0; i < RNC_WEIGHTS.length; i++) {
            sum += digit(rnc, i) * RNC_WEIGHTS[i];
        }
        int remainder = sum % 11;
        int expected = switch (remainder) {
            case 0 -> 2;
            case 1 -> 1;
            default -> 11 - remainder;
        };
        return digit(rnc, RNC_LENGTH - 1) == expected;
    }

    /** Cédula de 11 dígitos con dígito verificador Luhn (pesos alternos 1,2 sobre los 10 primeros dígitos). */
    public static boolean isValidCedula(String value) {
        String cedula = normalize(value);
        if (!hasDigits(cedula, CEDULA_LENGTH)) return false;
        int sum = 0;
        for (int i = 0; i < CEDULA_LENGTH - 1; i++) {
            int product = digit(cedula, i) * (i % 2 == 0 ? 1 : 2);
            sum += product > 9 ? product - 9 : product;
        }
        int expected = (10 - sum % 10) % 10;
        return digit(cedula, CEDULA_LENGTH - 1) == expected;
    }

    /** RNC o cédula válidos, según la longitud del valor normalizado. */
    public static boolean isValid(String value) {
        return isValidRnc(value) || isValidCedula(value);
    }

    private static boolean hasDigits(String value, int length) {
        if (value == null || value.length() != length) return false;
        for (int i = 0; i < length; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    private static int digit(String value, int index) {
        return value.charAt(index) - '0';
    }
}
