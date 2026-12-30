package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanySubscription;
import com.sanigest.contract.company.event.SubscriptionNoticeEvent.Kind;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CompanySubscriptionRepository extends JpaRepository<CompanySubscription, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM CompanySubscription s WHERE s.companyId = :companyId")
    Optional<CompanySubscription> findByCompanyIdForUpdate(@Param("companyId") Long companyId);

    List<CompanySubscription> findByComplimentaryFalseAndSuspendedFalseAndNextChargeAtLessThanEqualOrderByNextChargeAt(Instant now, Limit limit);

    /**
     * Companies with an expiry notice to send; {@link CompanySubscription#dueNotice} decides the notice.
     *
     * @param soon   {@code now} plus the reminder's lead time
     * @param recent before this moment, no notice is given of a move to read-only
     */
    @Query("""
        SELECT s.companyId FROM CompanySubscription s
        WHERE s.complimentary = false AND s.suspended = false AND ((s.lastNotice IS NULL AND (s.paid = false OR s.autoRenew = false) AND s.periodEnd > :now AND s.periodEnd <= :soon)
           OR (s.paid = false AND s.periodEnd <= :now AND s.graceUntil > :now
               AND (s.lastNotice IS NULL OR s.lastNotice <> :trialEnded))
           OR ((s.lastNotice IS NULL OR s.lastNotice <> :readOnly)
               AND ((s.paid = true AND s.autoRenew = false AND s.periodEnd <= :now AND s.periodEnd > :recent)
                   OR ((s.paid = false OR s.autoRenew = true) AND s.graceUntil <= :now AND s.graceUntil > :recent))))
        ORDER BY s.periodEnd""")
    List<Long> findCompanyIdsWithDueNotice(@Param("now") Instant now, @Param("soon") Instant soon,
        @Param("recent") Instant recent, @Param("trialEnded") Kind trialEnded, @Param("readOnly") Kind readOnly, Limit limit);

    /** Companies from before subscriptions. */
    @Query("SELECT c.id FROM Company c WHERE NOT EXISTS (SELECT 1 FROM CompanySubscription s WHERE s.companyId = c.id)")
    List<Long> findCompanyIdsWithoutSubscription();

    /** Reserves the only trial of an RNC or national ID. Atomic: 0 if it was already used. */
    @Modifying
    @Query(value = "INSERT INTO subscription_trials (tax_id, company_id) VALUES (:taxId, :companyId) "
        + "ON CONFLICT (tax_id) DO NOTHING", nativeQuery = true)
    int claimTrial(@Param("taxId") String taxId, @Param("companyId") Long companyId);

    /** Counts a question to the assistant. Atomic: 0 if {@code max} was already reached ({@code max} 0 = no limit). */
    @Modifying
    @Query(value = "INSERT INTO assistant_usage (company_id, month, questions) VALUES (:companyId, :month, 1) "
        + "ON CONFLICT (company_id, month) DO UPDATE SET questions = assistant_usage.questions + 1 "
        + "WHERE :max = 0 OR assistant_usage.questions < :max", nativeQuery = true)
    int useAssistantQuestion(@Param("companyId") Long companyId, @Param("month") LocalDate month, @Param("max") int max);

    @Modifying
    @Query(value = "UPDATE assistant_usage SET questions = questions - 1 "
        + "WHERE company_id = :companyId AND month = :month AND questions > 0", nativeQuery = true)
    int returnAssistantQuestion(@Param("companyId") Long companyId, @Param("month") LocalDate month);

    @Query(value = "SELECT COALESCE(SUM(questions), 0) FROM assistant_usage WHERE company_id = :companyId AND month = :month",
        nativeQuery = true)
    int assistantQuestions(@Param("companyId") Long companyId, @Param("month") LocalDate month);
}
