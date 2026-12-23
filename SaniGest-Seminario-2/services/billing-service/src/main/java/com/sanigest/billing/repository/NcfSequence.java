package com.sanigest.billing.repository;

import com.sanigest.billing.enums.InvoiceReceiptType;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.EntityManager;

import java.sql.Date;
import java.time.LocalDate;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Secuencia de NCF por empresa y serie ({@code B01}, {@code B02}) en {@code ncf_sequences} (db/invoices.sql): mismo
 * mecanismo atómico que {@link InvoiceNumberSequence}. Se consume solo al emitir; si la transacción se revierte, el NCF
 * no se gasta. El índice único {@code uk_invoices_company_ncf} es la garantía final.
 * <p>
 * Rango autorizado y vencimiento (DGII): si la fila de la serie tiene {@code range_end} o {@code expires_on}, emitir
 * fuera de ellos se rechaza. Sin valores (una serie nueva), solo se limita a los 8 dígitos del formato. La pantalla para
 * cargar los rangos autorizados es un trabajo pendiente (docs/invoice-api.md).
 */
@Repository
public class NcfSequence {

    static final long MAX_SEQUENCE = 99_999_999L;
    static final String EXHAUSTED = "receiptType: La secuencia de NCF autorizada para este comprobante está agotada";
    static final String EXPIRED = "receiptType: La secuencia de NCF autorizada para este comprobante está vencida";

    private final EntityManager entityManager;

    public NcfSequence(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    /**
     * Debe ejecutarse en la transacción de la emisión.
     *
     * @throws ServiceException INVALID_ARGUMENT si la serie está agotada o vencida para {@code issueDate}
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public String next(long companyId, InvoiceReceiptType receiptType, LocalDate issueDate) {
        Object[] row = (Object[]) entityManager.createNativeQuery("""
                INSERT INTO ncf_sequences (company_id, series, last_value) VALUES (:companyId, :series, 1)
                ON CONFLICT (company_id, series) DO UPDATE SET last_value = ncf_sequences.last_value + 1
                RETURNING last_value, range_end, expires_on""")
            .setParameter("companyId", companyId)
            .setParameter("series", receiptType.series())
            .getSingleResult();
        long value = ((Number) row[0]).longValue();
        Number rangeEnd = (Number) row[1];
        Object expiresOn = row[2];
        if (value > MAX_SEQUENCE || (rangeEnd != null && value > rangeEnd.longValue())) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, EXHAUSTED);
        }
        LocalDate expires = expiresOn instanceof Date date ? date.toLocalDate()
            : expiresOn instanceof LocalDate local ? local : null;
        if (expires != null && issueDate.isAfter(expires)) {
            throw new ServiceException(ErrorCode.INVALID_ARGUMENT, EXPIRED);
        }
        return format(receiptType, value);
    }

    static String format(InvoiceReceiptType receiptType, long value) {
        return receiptType.series() + String.format("%08d", value);
    }
}
