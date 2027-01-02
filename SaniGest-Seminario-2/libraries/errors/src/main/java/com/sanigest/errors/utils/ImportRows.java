package com.sanigest.errors.utils;

import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.ServiceException;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Converts or validates the rows of an import. It accumulates the validation errors of all the rows with their
 * position in front ({@code rows[3].taxId: Es obligatorio}), so that whoever imports them corrects them in one
 * go.
 */
public final class ImportRows {

    /** Maximum rows per request; a larger file is sent in several. */
    public static final int MAX = 100;
    /** The detail travels in the gRPC metadata, which allows only a few KB: no more rows are added once it is exceeded. */
    private static final int MAX_DETAILS = 1000;

    private ImportRows() {}

    /** @throws ServiceException INVALID_ARGUMENT if any row fails; any other error is propagated as is */
    public static <S, T> List<T> map(List<S> rows, Function<S, T> step) {
        return map("rows", rows, step);
    }

    /** The same for a list with another name: {@code field[3].taxId: Es obligatorio}. */
    public static <S, T> List<T> map(String field, List<S> rows, Function<S, T> step) {
        if (rows.isEmpty() || rows.size() > MAX) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": itemsBetween(min=1|max=" + MAX + ")");
        }
        var result = new ArrayList<T>(rows.size());
        var details = new StringBuilder();
        for (int i = 0; i < rows.size() && details.length() < MAX_DETAILS; i++) {
            try {
                result.add(step.apply(rows.get(i)));
            } catch (ServiceException exception) {
                if (exception.getCode() != ErrorCode.INVALID_ARGUMENT) throw exception;
                String prefix = field + "[" + i + "].";
                details.append(details.isEmpty() ? "" : "; ")
                    .append(prefix).append(exception.getMessage().replace("; ", "; " + prefix));
            }
        }
        if (!details.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, details.toString());
        }
        return result;
    }
}
