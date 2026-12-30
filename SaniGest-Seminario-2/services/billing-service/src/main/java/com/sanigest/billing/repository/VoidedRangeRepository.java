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

    /** From most recent to oldest. */
    List<VoidedRange> findByCompanyIdOrderByCreatedAtDesc(long companyId, Limit limit);

    /** Those of a series ({@code B} or {@code E}) from {@code from}, inclusive, to {@code to}, exclusive. */
    List<VoidedRange> findByCompanyIdAndSeriesStartingWithAndCreatedAtGreaterThanEqualAndCreatedAtLessThanOrderByCreatedAt(
        long companyId, String series, Instant from, Instant to);

    /** Of every company: only for the background submission. */
    @Query("SELECT v.id FROM VoidedRange v WHERE v.nextAttemptAt <= :now ORDER BY v.nextAttemptAt")
    List<UUID> findDue(@Param("now") Instant now, Limit limit);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT v FROM VoidedRange v WHERE v.id = :id")
    Optional<VoidedRange> findForUpdate(@Param("id") UUID id);
}
