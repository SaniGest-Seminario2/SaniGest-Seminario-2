package com.sanigest.billing.repository;

import com.sanigest.billing.entity.VoidedRange;

import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface VoidedRangeRepository extends JpaRepository<VoidedRange, UUID> {

    /** De la más reciente a la más antigua. */
    List<VoidedRange> findByCompanyIdOrderByCreatedAtDesc(long companyId, Limit limit);

    /** Las de una serie ({@code B} o {@code E}) desde {@code from}, inclusive, hasta {@code to}, exclusive. */
    List<VoidedRange> findByCompanyIdAndSeriesStartingWithAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAt(
        long companyId, String series, Instant from, Instant to);

    /** De todas las empresas: solo para el envío en segundo plano. */
    @Query("SELECT v.id FROM VoidedRange v WHERE v.nextAttemptAt <= :now ORDER BY v.nextAttemptAt")
    List<UUID> findDue(@Param("now") Instant now, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM VoidedRange v WHERE v.id = :id")
    Optional<VoidedRange> findForUpdate(@Param("id") UUID id);
}
