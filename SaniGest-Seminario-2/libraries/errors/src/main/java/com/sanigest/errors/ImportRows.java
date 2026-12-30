package com.sanigest.errors;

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
        if (rows.isEmpty() || rows.size() > MAX) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, "rows: Debe tener entre 1 y " + MAX + " elementos");
        }
        var result = new ArrayList<T>(rows.size());
        var details = new StringBuilder();
        for (int i = 0; i < rows.size() && details.length() < MAX_DETAILS; i++) {
            try {
                result.add(step.apply(rows.get(i)));
            } catch (ServiceException e) {
                if (e.getCode() != ErrorCode.INVALID_ARGUMENT) throw e;
                String prefix = "rows[" + i + "].";
                details.append(details.isEmpty() ? "" : "; ")
                    .append(prefix).append(e.getMessage().replace("; ", "; " + prefix));
            }
        }
        if (!details.isEmpty()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, details.toString());
        }
        return result;
    }
}
