package com.sanigest.billing.repository.query;

import com.sanigest.billing.dtos.report.It1SalesTotals.Lines;
import com.sanigest.billing.dtos.report.It1SalesTotals.Notes;
import com.sanigest.billing.dtos.report.It1SalesTotals.Sales;
import com.sanigest.billing.enums.status.InvoiceStatus;

import jakarta.persistence.EntityManager;

import java.time.LocalDate;
import java.util.List;

import org.springframework.stereotype.Repository;

/** Sales and credit notes of a date range, added up in the database for the IT-1. The amounts are without taxes. */
@Repository
public class It1SalesQuery {

    private final EntityManager entityManager;

    public It1SalesQuery(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    public List<Sales> findSales(long companyId, LocalDate from, LocalDate to) {
        return entityManager.createQuery("""
                SELECT i.receiptType, i.paymentCondition, i.paymentMethod, i.incomeType, COUNT(i), SUM(i.subtotal - i.discount),
                       SUM(i.total)
                FROM Invoice i WHERE i.companyId = :companyId AND i.status = :status AND i.issueDate BETWEEN :from AND :to
                GROUP BY i.receiptType, i.paymentCondition, i.paymentMethod, i.incomeType""", Sales.class)
            .setParameter("companyId", companyId).setParameter("status", InvoiceStatus.ISSUED)
            .setParameter("from", from).setParameter("to", to).getResultList();
    }

    public List<Notes> findNotes(long companyId, LocalDate from, LocalDate to) {
        return entityManager.createQuery("""
                SELECT n.itbisExcluded, n.incomeType, COUNT(n), SUM(n.subtotal - n.discount)
                FROM CreditNote n WHERE n.companyId = :companyId AND n.issueDate BETWEEN :from AND :to
                GROUP BY n.itbisExcluded, n.incomeType""", Notes.class)
            .setParameter("companyId", companyId).setParameter("from", from).setParameter("to", to).getResultList();
    }

    public List<Lines> soldLines(long companyId, LocalDate from, LocalDate to) {
        return entityManager.createQuery("""
                SELECT i.receiptType, l.itbisRate, l.itbisExempt, l.productType, i.incomeType, SUM(l.subtotal - l.discount), SUM(l.itbis)
                FROM Invoice i JOIN i.lines l
                WHERE i.companyId = :companyId AND i.status = :status AND i.issueDate BETWEEN :from AND :to
                GROUP BY i.receiptType, l.itbisRate, l.itbisExempt, l.productType, i.incomeType""", Lines.class)
            .setParameter("companyId", companyId).setParameter("status", InvoiceStatus.ISSUED)
            .setParameter("from", from).setParameter("to", to).getResultList();
    }

    /** Without the notes more than 30 days old. */
    public List<Lines> creditedLines(long companyId, LocalDate from, LocalDate to) {
        return entityManager.createQuery("""
                SELECT i.receiptType, l.credited.itbisRate, l.credited.itbisExempt, l.credited.productType, n.incomeType,
                       SUM(l.credited.subtotal - l.credited.discount), SUM(l.credited.itbis)
                FROM CreditNote n JOIN n.lines l JOIN Invoice i ON i.id = n.invoiceId
                WHERE n.companyId = :companyId AND n.issueDate BETWEEN :from AND :to
                  AND (n.itbisExcluded IS NULL OR n.itbisExcluded = FALSE)
                GROUP BY i.receiptType, l.credited.itbisRate, l.credited.itbisExempt, l.credited.productType, n.incomeType""", Lines.class)
            .setParameter("companyId", companyId).setParameter("from", from).setParameter("to", to).getResultList();
    }
}
