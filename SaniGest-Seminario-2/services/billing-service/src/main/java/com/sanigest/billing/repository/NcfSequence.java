package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.AssignedNcf;
import com.sanigest.billing.dtos.FiscalSequence;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.EntityManager;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.stream.Stream;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * NCF sequence per company and series ({@link #SERIES}) in {@code ncf_sequences} (db/invoices.sql): same atomic
 * mechanism as {@link InvoiceNumberSequence}. It is consumed only when issuing; if the transaction is rolled back, the
 * NCF is not spent. The unique index {@code uk_invoices_company_ncf} is the final guarantee.
 * <p>
 * Authorized range and expiry (DGII): the company loads them ({@link #setRange}). Without a range, or outside it,
 * issuing is rejected.
 */
@Repository
public class NcfSequence {

    /** Traditional ({@code B}, 8 digits) and electronic ({@code E}, 10 digits). */
    public static final List<String> SERIES = List.of("B01", "B02", "B04", "B14", "B15", "E31", "E32", "E34", "E44",
        "E45");

    static final String RANGE_REQUIRED = "receiptType: Carga el rango %s autorizado por la DGII en Empresa y equipo, "
        + "Comprobantes, para emitir este comprobante";
    static final String ALREADY_USED = "from: Debe ser mayor que el último número emitido (%d)";
    static final String EXHAUSTED = "receiptType: La secuencia de NCF autorizada para este comprobante está agotada";
    static final String EXPIRED = "receiptType: La secuencia de NCF autorizada para este comprobante está vencida";

    static final String VOIDED = "from: Los números %d a %d están anulados";
    static final String NO_RANGE = "from: Carga primero el rango autorizado";
    static final String NOTHING_LEFT = "from: No quedan números sin usar en el rango";
    static final String NOT_AT_AN_END = "from: Anula desde el próximo número (%d) o hasta el último del rango (%d)";
    static final String OUTSIDE = "from: Solo se anulan números sin usar del rango: del %d al %d";

    private final EntityManager entityManager;

    public NcfSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** The next one for an invoice. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AssignedNcf next(long companyId, InvoiceReceiptType receiptType, boolean electronic, LocalDate issueDate) {
        return next(companyId, receiptType.series(electronic), issueDate);
    }

    /** The next one for a credit note. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String nextCreditNote(long companyId, boolean electronic, LocalDate issueDate) {
        return next(companyId, electronic ? "E34" : "B04", issueDate).value();
    }

    /**
     * It must run in the issue's transaction.
     *
     * @throws ServiceException INVALID_ARGUMENT if the series has no range, or is exhausted or expired for
     * {@code issueDate}
     */
    private AssignedNcf next(long companyId, String series, LocalDate issueDate) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                INSERT INTO ncf_sequences (company_id, series, last_value) VALUES (:companyId, :series, 1)
                ON CONFLICT (company_id, series) DO UPDATE SET last_value = ncf_sequences.last_value + 1
                RETURNING last_value, range_end, expires_on""")
            .setParameter("companyId", companyId)
            .setParameter("series", series)
            .getSingleResult();
        long value = ((Number) row[0]).longValue();
        Number rangeEnd = (Number) row[1];
        Object expiresOn = row[2];
        // An NCF outside what was authorized is not valid for the DGII.
        if (rangeEnd == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, RANGE_REQUIRED.formatted(series));
        }
        if (value > maxNumber(series) || value > rangeEnd.longValue()) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, EXHAUSTED);
        }
        LocalDate expires = localDate(expiresOn);
        if (expires != null && issueDate.isAfter(expires)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, EXPIRED);
        }
        return new AssignedNcf(series + String.format("%0" + digits(series) + "d", value), expires);
    }

    /**
     * Loads the authorized range. The {@code INSERT} locks the row: a simultaneous issue waits and uses the new range,
     * and the check sees the already committed ones. It can be corrected as long as nothing is issued within it.
     *
     * @throws ServiceException INVALID_ARGUMENT if {@code from} was already issued: a number is never repeated
     */
    @Transactional
    public void setRange(long companyId, String series, long from, long to, LocalDate expiresOn) {
        entityManager.createNativeQuery("""
                INSERT INTO ncf_sequences (company_id, series, last_value, range_end, expires_on)
                VALUES (:companyId, :series, :last, :end, CAST(:expiresOn AS date))
                ON CONFLICT (company_id, series) DO UPDATE
                SET last_value = EXCLUDED.last_value, range_end = EXCLUDED.range_end, expires_on = EXCLUDED.expires_on""")
            .setParameter("companyId", companyId)
            .setParameter("series", series)
            .setParameter("last", from - 1)
            .setParameter("end", to)
            .setParameter("expiresOn", expiresOn == null ? null : expiresOn.toString())
            .executeUpdate();
        // All those of a series have the same length: the highest as text is the highest as a number.
        var last = (String) entityManager.createNativeQuery(
                """
                SELECT max(ncf) FROM (SELECT company_id, ncf FROM invoices
                                      UNION ALL SELECT company_id, ncf FROM credit_notes) issued
                WHERE company_id = :companyId AND ncf LIKE :series || '%'""")
            .setParameter("companyId", companyId)
            .setParameter("series", series)
            .getSingleResult();
        long issued = last == null ? 0 : Long.parseLong(last.substring(series.length()));
        if (from <= issued) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, ALREADY_USED.formatted(issued));
        }
        Stream<?> overlapping = entityManager.createNativeQuery("""
                SELECT from_number, to_number FROM ncf_voids
                WHERE company_id = :companyId AND series = :series AND from_number <= :to AND to_number >= :from
                ORDER BY from_number LIMIT 1""")
            .setParameter("companyId", companyId)
            .setParameter("series", series)
            .setParameter("from", from)
            .setParameter("to", to)
            .getResultStream();
        var voided = (Object[]) overlapping.findFirst().orElse(null);
        if (voided != null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, VOIDED.formatted(voided[0], voided[1]));
        }
    }

    /**
     * Removes unused numbers from the range, from one of its two ends: that way there is never a gap that issuing would
     * have to skip.
     *
     * @throws ServiceException INVALID_ARGUMENT if they are not unused in the loaded range
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void removeFromRange(long companyId, String series, long from, long to) {
        // Locked: a simultaneous issue waits and takes the number that follows the voided ones.
        Stream<?> locked = entityManager.createNativeQuery("""
                SELECT last_value, range_end FROM ncf_sequences
                WHERE company_id = :companyId AND series = :series FOR UPDATE""")
            .setParameter("companyId", companyId)
            .setParameter("series", series)
            .getResultStream();
        var row = (Object[]) locked.findFirst().orElse(null);
        if (row == null || row[1] == null) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NO_RANGE);
        long next = ((Number) row[0]).longValue() + 1;
        long end = ((Number) row[1]).longValue();
        if (next > end) throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NOTHING_LEFT);
        if (from < next || to > end) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, OUTSIDE.formatted(next, end));
        }
        if (from != next && to != end) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, NOT_AT_AN_END.formatted(next, end));
        }
        entityManager.createNativeQuery("""
                UPDATE ncf_sequences SET last_value = :last, range_end = :end
                WHERE company_id = :companyId AND series = :series""")
            .setParameter("companyId", companyId)
            .setParameter("series", series)
            .setParameter("last", from == next ? to : next - 1)
            .setParameter("end", from == next ? end : from - 1)
            .executeUpdate();
    }

    /** Every series, including those not used yet. */
    @Transactional(readOnly = true)
    public List<FiscalSequence> list(long companyId) {
        List<?> rows = entityManager.createNativeQuery(
                "SELECT series, last_value, range_end, expires_on FROM ncf_sequences WHERE company_id = :companyId")
            .setParameter("companyId", companyId).getResultList();
        return SERIES.stream().map(series -> rows.stream().map(Object[].class::cast)
            .filter(r -> series.equals(r[0]))
            .map(r -> new FiscalSequence(series, ((Number) r[1]).longValue() + 1,
                r[2] == null ? null : ((Number) r[2]).longValue(), localDate(r[3])))
            .findFirst().orElseGet(() -> new FiscalSequence(series, 1, null, null))).toList();
    }

    public static long maxNumber(String series) {
        return digits(series) == 10 ? 9_999_999_999L : 99_999_999L;
    }

    private static int digits(String series) {
        return series.startsWith("E") ? 10 : 8;
    }

    private static LocalDate localDate(Object value) {
        return value instanceof Date date ? date.toLocalDate() : value instanceof LocalDate local ? local : null;
    }
}
