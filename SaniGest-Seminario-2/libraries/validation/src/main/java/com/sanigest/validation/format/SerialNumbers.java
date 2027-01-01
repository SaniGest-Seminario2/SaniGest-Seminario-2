package com.sanigest.validation.format;

import com.sanigest.validation.ValidationErrors;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/** Serial numbers of a line of a document: how they are written, and that there is one for each unit. */
public final class SerialNumbers {

    public static final int MAX_LENGTH = 60;
    /** In a line. */
    public static final int MAX_COUNT = 500;

    /** Printable ASCII without what separates a pasted list: spaces at the ends, commas, semicolons, bars and brackets. */
    private static final Pattern VALID = Pattern.compile("[!-~&&[^,;|()=]](?:[ -~&&[^,;|()=]]{0,58}[!-~&&[^,;|()=]])?");

    private SerialNumbers() {}

    /** The same serial is written in uppercase or lowercase, depending on who reads the label. */
    public static List<String> parse(List<String> values, String field, ValidationErrors errors) {
        if (values.size() > MAX_COUNT) {
            errors.reject(field, "listUpTo(max=" + MAX_COUNT + ")");
            return List.of();
        }
        var serials = new ArrayList<String>();
        var seen = new HashSet<String>();
        for (String value : values) {
            String serial = value.strip().toUpperCase(Locale.ROOT);
            if (!isValid(serial)) errors.reject(field, "invalidSerial");
            else if (!seen.add(serial)) errors.reject(field, "serialRepeated(serial=" + serial + ")");
            else serials.add(serial);
        }
        return List.copyOf(serials);
    }

    public static boolean isValid(String serial) {
        return VALID.matcher(serial).matches();
    }

    /** One for each unit. @param path of the line, with its dot */
    public static void requireOnePerUnit(BigDecimal quantity, List<String> serials, String path, ValidationErrors errors) {
        if (quantity.stripTrailingZeros().scale() > 0) {
            errors.reject(path + "quantity", "mustBeInteger");
        } else if (quantity.compareTo(BigDecimal.valueOf(serials.size())) != 0) {
            errors.reject(path + "serials", "serialsMustMatch(quantity=" + quantity.stripTrailingZeros().toPlainString() + ")");
        }
    }

    /** All of them are in {@code allowed}. @param path of the line, with its dot */
    public static void requireIn(List<String> allowed, List<String> serials, String path, ValidationErrors errors) {
        serials.stream().filter(serial -> !allowed.contains(serial)).findFirst()
            .ifPresent(serial -> errors.reject(path + "serials", "serialNotInDocument(serial=" + serial + ")"));
    }
}
