package com.sanigest.billing.repository;

import com.sanigest.billing.entity.CollectionReminder;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CollectionReminderRepository extends JpaRepository<CollectionReminder, UUID> {

    /** Of those receivables, the ones already reminded that day. */
    @Query("""
        SELECT r.invoiceId FROM CollectionReminder r
        WHERE r.companyId = :companyId AND r.sentOn = :day AND r.invoiceId IN :invoiceIds""")
    Set<UUID> findReminded(@Param("companyId") long companyId, @Param("day") LocalDate day,
        @Param("invoiceIds") Collection<UUID> invoiceIds);

    /** Those of these receivables from a given day on. */
    List<CollectionReminder> findByCompanyIdAndInvoiceIdInAndSentOnGreaterThanEqual(long companyId, Collection<UUID> invoiceIds,
        LocalDate from);

    @Query("SELECT MAX(r.sentOn) FROM CollectionReminder r WHERE r.companyId = :companyId AND r.invoiceId = :invoiceId")
    Optional<LocalDate> findLastSentOn(@Param("companyId") long companyId, @Param("invoiceId") UUID invoiceId);
}
