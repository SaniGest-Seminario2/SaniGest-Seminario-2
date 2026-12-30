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
 * Invoices issued per company and calendar month in {@code invoice_usage} (db/invoices.sql): same atomic mechanism as
 * {@link InvoiceNumberSequence}. It counts the month of issue, not the invoice's date. Drafts do not count.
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
     * It must run in the issue's transaction: if it is rolled back, it is not counted.
     *
     * @param max 0 = no limit; it is counted anyway, so that usage is correct if there is one later
     * @throws ServiceException RESOURCE_EXHAUSTED if the plan includes no more invoices this month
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

    /** Issued in the current month. */
    @Transactional(readOnly = true)
    public int used(long companyId) {
        return ((Number) entityManager.createNativeQuery(
                "SELECT COALESCE(SUM(issued), 0) FROM invoice_usage WHERE company_id = :companyId AND month = :month")
            .setParameter("companyId", companyId)
            .setParameter("month", calendar.today().withDayOfMonth(1))
            .getSingleResult()).intValue();
    }

    /** Issued this month by each company; those that issued none do not appear. For the platform panel. */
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
