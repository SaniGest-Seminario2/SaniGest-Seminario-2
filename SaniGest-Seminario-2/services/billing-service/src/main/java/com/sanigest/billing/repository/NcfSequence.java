package com.sanigest.billing.repository;

import com.sanigest.billing.dtos.FiscalSequence;
import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.EntityManager;

import java.sql.Date;
import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Secuencia de NCF por empresa y serie ({@link #SERIES}) en {@code ncf_sequences} (db/invoices.sql): mismo
 * mecanismo atómico que {@link InvoiceNumberSequence}. Se consume solo al emitir; si la transacción se revierte, el NCF
 * no se gasta. El índice único {@code uk_invoices_company_ncf} es la garantía final.
 * <p>
 * Rango autorizado y vencimiento (DGII): si la fila de la serie tiene {@code range_end} o {@code expires_on}, emitir
 * fuera de ellos se rechaza. Sin valores (una serie nueva), solo se limita a los dígitos del formato; las
 * electrónicas exigen rango. Los carga la empresa ({@link #setRange}).
 */
@Repository
public class NcfSequence {

    /** Tradicionales ({@code B}, 8 dígitos) y electrónicas ({@code E}, 10 dígitos). */
    public static final List<String> SERIES = List.of("B01", "B02", "B04", "E31", "E32", "E34");

    static final String RANGE_REQUIRED = "receiptType: Carga el rango de e-NCF autorizado por la DGII en Empresa y "
        + "equipo, Comprobantes, para emitir comprobantes electrónicos";
    static final String ALREADY_USED = "from: Debe ser mayor que el último número emitido (%d)";
    static final String EXHAUSTED = "receiptType: La secuencia de NCF autorizada para este comprobante está agotada";
    static final String EXPIRED = "receiptType: La secuencia de NCF autorizada para este comprobante está vencida";

    private final EntityManager entityManager;

    public NcfSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /** El siguiente de una factura. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId, InvoiceReceiptType receiptType, boolean electronic, LocalDate issueDate) {
        return next(companyId, receiptType.series(electronic), issueDate);
    }

    /** El siguiente de una nota de crédito. */
    @Transactional(propagation = Propagation.MANDATORY)
    public String nextCreditNote(long companyId, boolean electronic, LocalDate issueDate) {
        return next(companyId, electronic ? "E34" : "B04", issueDate);
    }

    /**
     * Debe ejecutarse en la transacción de la emisión.
     *
     * @throws ServiceException INVALID_ARGUMENT si la serie está agotada o vencida para {@code issueDate}
     */
    private String next(long companyId, String series, LocalDate issueDate) {
        boolean electronic = series.startsWith("E");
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
        // Sin rango cargado, un e-NCF inventado lo rechazaría la DGII.
        if (electronic && rangeEnd == null) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, RANGE_REQUIRED);
        }
        if (value > maxNumber(series) || (rangeEnd != null && value > rangeEnd.longValue())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, EXHAUSTED);
        }
        LocalDate expires = localDate(expiresOn);
        if (expires != null && issueDate.isAfter(expires)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, EXPIRED);
        }
        return series + String.format("%0" + digits(series) + "d", value);
    }

    /**
     * Carga el rango autorizado. El {@code INSERT} bloquea la fila: una emisión simultánea espera y usa el rango nuevo, y
     * las ya confirmadas las ve la comprobación. Se puede corregir mientras no se emita dentro de él.
     *
     * @throws ServiceException INVALID_ARGUMENT si {@code from} ya se emitió: un número nunca se repite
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
        // Todos los de una serie tienen el mismo largo: el mayor como texto es el mayor como número.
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
    }

    /** Todas las series, también las que aún no se han usado. */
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
