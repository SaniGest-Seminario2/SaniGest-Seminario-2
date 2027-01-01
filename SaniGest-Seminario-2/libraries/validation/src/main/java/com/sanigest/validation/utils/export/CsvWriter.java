package com.sanigest.validation.utils.export;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The application's CSV format (the frontend's {@code shared/lib/csv.ts}): {@code ;} separator, UTF-8 BOM for Excel, CRLF,
 * everything quoted and formulas neutralized.
 */
public final class CsvWriter {

    private static final Pattern NUMBER = Pattern.compile("-?\\d+(\\.\\d+)?");

    private CsvWriter() {}

    /** @param rows the headers are the first one */
    public static byte[] of(List<List<String>> rows) {
        return rows.stream().map(fields -> fields.stream().map(CsvWriter::escape).collect(Collectors.joining(";")))
            .collect(Collectors.joining("\r\n", "\uFEFF", "")).getBytes(StandardCharsets.UTF_8);
    }

    /** A text that starts like a formula gets a leading {@code '}: Excel would run it. A negative number is not one. */
    static String escape(String value) {
        boolean formula = !value.isEmpty() && "=+-@\t\r".indexOf(value.charAt(0)) >= 0 && !NUMBER.matcher(value).matches();
        return '"' + (formula ? "'" : "") + value.replace("\"", "\"\"") + '"';
    }
}
