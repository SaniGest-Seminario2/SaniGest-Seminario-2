package com.sanigest.grpc.company;

import com.sanigest.contract.company.v1.CheckPermissionsResponse;
import com.sanigest.errors.enums.ErrorCode;
import com.sanigest.errors.exceptions.CommonErrors;
import com.sanigest.errors.exceptions.ServiceException;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * The company's closed months (docs/month-close.md): nothing dated up to {@code through}, inclusive, is recorded, edited
 * or voided. It arrives with the permissions, so checking it does not cost another call; and, like them, it is not atomic
 * with the write that checks it.
 *
 * @param through last closed day; {@code null} if there is none
 */
public record ClosedMonths(LocalDate through) {

    public static final ClosedMonths NONE = new ClosedMonths(null);

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/uuuu");

    /** An unreadable date is an error, never "nothing closed". */
    public static ClosedMonths of(CheckPermissionsResponse response) {
        if (response.getClosedThrough().isEmpty()) return NONE;
        try {
            return new ClosedMonths(LocalDate.parse(response.getClosedThrough()));
        } catch (DateTimeParseException exception) {
            throw CommonErrors.internal();
        }
    }

    public boolean includes(LocalDate date) {
        return through != null && !date.isAfter(through);
    }

    public String message() {
        return "monthClosed(date=" + DATE.format(through) + ")";
    }

    /** @throws ServiceException INVALID_ARGUMENT, on {@code field}, if the date falls in a closed month */
    public void requireOpen(String field, LocalDate date) {
        if (includes(date)) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, field + ": " + message());
    }
}
