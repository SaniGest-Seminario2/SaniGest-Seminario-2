package com.sanigest.validation;

/**
 * Teléfonos para negocios dominicanos. Sin {@code +} el número es local: 10 dígitos con código de área 809, 829 u 849
 * ({@code 809-555-1234}, {@code (829) 555-9876}, {@code 1 849 555 0000}). Un número extranjero se acepta solo con
 * {@code +} y código de país: un cliente o proveedor puede estar fuera del país, pero un número local incompleto o con
 * un área ajena es casi siempre un error de tecleo.
 * <p>
 * Son constantes para usarlas en {@code @Pattern}. La longitud máxima (20) es la de las columnas de teléfono.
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
