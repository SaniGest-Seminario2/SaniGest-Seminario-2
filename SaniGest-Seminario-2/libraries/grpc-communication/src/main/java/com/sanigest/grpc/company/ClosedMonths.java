package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.errors.CommonErrors;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Meses cerrados de la empresa (docs/month-close.md): nada con fecha hasta {@code through}, inclusive, se registra, edita
 * ni anula. Llega con los permisos, así que comprobarlo no cuesta otra llamada; y, como ellos, no es atómico con la
 * escritura que lo consulta.
 *
 * @param through último día cerrado; {@code null} si no hay ninguno
 */
public record ClosedMonths(LocalDate through) {

    public static final ClosedMonths NONE = new ClosedMonths(null);

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    /** Una fecha ilegible es un error, nunca "nada cerrado". */
    public static ClosedMonths of(CheckPermissionsResponse response) {
        if (response.getClosedThrough().isEmpty()) return NONE;
        try {
            return new ClosedMonths(LocalDate.parse(response.getClosedThrough()));
        } catch (DateTimeParseException e) {
            throw CommonErrors.internal();
        }
    }

    public boolean includes(LocalDate date) {
        return through != null && !date.isAfter(through);
    }

    public String message() {
        return "El mes está cerrado: los libros están cerrados hasta el " + DATE.format(through);
    }

    /** @throws ServiceException INVALID_ARGUMENT, en {@code field}, si la fecha cae en un mes cerrado */
    public void requireOpen(String field, LocalDate date) {
        if (includes(date)) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message());
    }
}
