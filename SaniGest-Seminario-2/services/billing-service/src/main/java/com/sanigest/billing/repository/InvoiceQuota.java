package com.sanigest.billing.repository;

import com.sanigest.billing.config.BusinessCalendar;
import com.sanigest.errors.ErrorCode;
import com.sanigest.errors.ServiceException;

import jakarta.persistence.EntityManager;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Facturas emitidas por empresa y mes calendario en {@code invoice_usage} (db/invoices.sql): mismo mecanismo atómico que
 * {@link InvoiceNumberSequence}. Cuenta el mes en que se emite, no la fecha de la factura. Los borradores no cuentan.
 */
@Repository
public class InvoiceQuota {

    static final String EXHAUSTED = "La empresa ya emitió las %d facturas que incluye su plan este mes. Guárdela como "
        + "borrador y emítala al ampliar el plan o el próximo mes";

    private final EntityManager entityManager;
    private final BusinessCalendar calendar;

    public InvoiceQuota(EntityManager entityManager, BusinessCalendar calendar) {
        this.entityManager = entityManager;
        this.calendar = calendar;
    }

    /**
     * Debe ejecutarse en la transacción de la emisión: si se revierte, no se cuenta.
     *
     * @param max 0 = sin límite; se cuenta igual, para que el consumo sea correcto si después lo hay
     * @throws ServiceException RESOURCE_EXHAUSTED si el plan no incluye más facturas este mes
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void use(long companyId, int max) {
        int updated = entityManager.createNativeQuery("""
                INSERT INTO invoice_usage (company_id, month, issued) VALUES (:companyId, :month, 1)
                ON CONFLICT (company_id, month) DO UPDATE SET issued = invoice_usage.issued + 1
                WHERE :max = 0 OR invoice_usage.issued < :max""")
            .setParameter("companyId", companyId)
            .setParameter("month", calendar.today().withDayOfMonth(1))
            .setParameter("max", max)
            .executeUpdate();
        if (updated == 0) {
            throw new ServiceException(ErrorCode.RESOURCE_EXHAUSTED, EXHAUSTED.formatted(max));
        }
    }

    /** Emitidas en el mes en curso. */
    @Transactional(readOnly = true)
    public int used(long companyId) {
        return ((Number) entityManager.createNativeQuery(
                "SELECT COALESCE(SUM(issued), 0) FROM invoice_usage WHERE company_id = :companyId AND month = :month")
            .setParameter("companyId", companyId)
            .setParameter("month", calendar.today().withDayOfMonth(1))
            .getSingleResult()).intValue();
    }

    /** Emitidas este mes por cada empresa; las que no emitieron ninguna no aparecen. Para el panel de plataforma. */
    @Transactional(readOnly = true)
    public Map<Long, Integer> issuedThisMonth(Collection<Long> companyIds) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = entityManager.createNativeQuery(
                "SELECT company_id, issued FROM invoice_usage WHERE month = :month AND company_id IN (:companyIds)")
            .setParameter("month", calendar.today().withDayOfMonth(1))
            .setParameter("companyIds", companyIds)
            .getResultList();
        return rows.stream().collect(Collectors.toMap(r -> ((Number) r[0]).longValue(), r -> ((Number) r[1]).intValue()));
    }
}
