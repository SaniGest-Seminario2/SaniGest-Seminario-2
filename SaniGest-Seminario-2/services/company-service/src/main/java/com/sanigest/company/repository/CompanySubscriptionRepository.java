package com.sanigest.company.repository;

import com.sanigest.company.entity.CompanySubscription;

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

    List<CompanySubscription> findByNextChargeAtLessThanEqualOrderByNextChargeAt(Instant now, Limit limit);

    /** Empresas anteriores a las suscripciones. */
    @Query("SELECT c.id FROM Company c WHERE NOT EXISTS (SELECT 1 FROM CompanySubscription s WHERE s.companyId = c.id)")
    List<Long> findCompanyIdsWithoutSubscription();

    /** Reserva la única prueba de un RNC o cédula. Atómico: 0 si ya se usó. */
    @Modifying
    @Query(value = "INSERT INTO subscription_trials (tax_id, company_id) VALUES (:taxId, :companyId) "
        + "ON CONFLICT (tax_id) DO NOTHING", nativeQuery = true)
    int claimTrial(@Param("taxId") String taxId, @Param("companyId") Long companyId);

    /** Cuenta una pregunta al asistente. Atómico: 0 si ya se alcanzó {@code max} ({@code max} 0 = sin límite). */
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
