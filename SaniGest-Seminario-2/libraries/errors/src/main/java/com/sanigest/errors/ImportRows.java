package com.sanigest.errors;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Convierte o valida las filas de una importación. Acumula los errores de validación de todas las filas con su
 * posición delante ({@code rows[3].taxId: Es obligatorio}), para que quien importa los corrija de una vez.
 */
public final class ImportRows {

    /** Máximo de filas por solicitud; un archivo mayor se envía en varias. */
    public static final int MAX = 100;
    /** El detalle viaja en los metadatos de gRPC, que admiten pocos KB: no se añaden más filas al superarlo. */
    private static final int MAX_DETAILS = 1000;

    private ImportRows() {}

    /** @throws ServiceException INVALID_ARGUMENT si falla alguna fila; cualquier otro error se propaga tal cual */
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
