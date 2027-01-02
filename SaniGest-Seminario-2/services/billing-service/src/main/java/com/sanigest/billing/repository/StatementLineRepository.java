package com.sanigest.billing.repository;

import com.sanigest.billing.entity.StatementLine;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface StatementLineRepository extends JpaRepository<StatementLine, UUID> {

    /** Until the end of the transaction: the changes to an account's reconciliation go one after the other. */
    @Query(value = "SELECT CAST(pg_advisory_xact_lock(hashtextextended(:key, 0)) AS text)", nativeQuery = true)
    String lock(String key);

    Optional<StatementLine> findByCompanyIdAndAccountIdAndId(long companyId, UUID accountId, UUID id);

    List<StatementLine> findByCompanyIdAndAccountIdAndDateIn(long companyId, UUID accountId, Collection<LocalDate> dates);

    /** @param reconciled {@code null} = all */
    @Query("""
        SELECT l FROM StatementLine l
        WHERE l.companyId = :companyId AND l.accountId = :accountId AND l.date BETWEEN :from AND :to
          AND (:reconciled IS NULL OR (:reconciled = TRUE AND l.reconciledAt IS NOT NULL)
               OR (:reconciled = FALSE AND l.reconciledAt IS NULL))
        ORDER BY l.date DESC, l.importedAt DESC, l.id""")
    Page<StatementLine> findPeriod(long companyId, UUID accountId, LocalDate from, LocalDate to, Boolean reconciled,
        Pageable page);

    @Query("""
        SELECT l FROM StatementLine l
        WHERE l.companyId = :companyId AND l.accountId = :accountId AND l.date BETWEEN :from AND :to
          AND l.reconciledAt IS NULL""")
    List<StatementLine> findPending(long companyId, UUID accountId, LocalDate from, LocalDate to);

    @Query("""
        SELECT COUNT(l) AS lines, COUNT(CASE WHEN l.reconciledAt IS NULL THEN 1 END) AS pending, SUM(l.amount) AS net
        FROM StatementLine l
        WHERE l.companyId = :companyId AND l.accountId = :accountId AND l.date BETWEEN :from AND :to""")
    Totals calculateTotals(long companyId, UUID accountId, LocalDate from, LocalDate to);

    interface Totals {
        long getLines();
        long getPending();
        /** {@code null} without lines. */
        BigDecimal getNet();
    }

    @Modifying
    @Query("""
        DELETE FROM StatementLine l
        WHERE l.companyId = :companyId AND l.accountId = :accountId AND l.date BETWEEN :from AND :to
          AND l.reconciledAt IS NULL""")
    int deletePending(long companyId, UUID accountId, LocalDate from, LocalDate to);
}
