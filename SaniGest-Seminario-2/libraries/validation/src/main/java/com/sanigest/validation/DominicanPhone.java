package com.sanigest.validation;

/**
 * Phone numbers for Dominican businesses. Without {@code +} the number is local: 10 digits with area code 809, 829 or
 * 849 ({@code 809-555-1234}, {@code (829) 555-9876}, {@code 1 849 555 0000}). A foreign number is accepted only with
 * {@code +} and a country code: a customer or supplier may be abroad, but an incomplete local number or one with a
 * foreign area code is almost always a typing error.
 * <p>
 * They are constants for use in {@code @Pattern}. The maximum length (20) is that of the phone columns.
 */
public final class DominicanPhone {

    private static final String SUBSCRIBER = "[ -]?[0-9]{3}[ -]?[0-9]{4}";

    public static final String PATTERN =
        "(?:1[ -]?)?(?:\\(8[024]9\\)|8[024]9)" + SUBSCRIBER
            + "|\\+1[ -]?(?:\\([2-9][0-9]{2}\\)|[2-9][0-9]{2})" + SUBSCRIBER
            + "|(?=.{8,20}$)\\+[2-9](?:[ ()-]*[0-9]){6,14}";

    public static final String MESSAGE =
        "Debe ser un teléfono válido (10 dígitos con 809, 829 u 849, o internacional con + y código de país)";

    private DominicanPhone() {}
}
