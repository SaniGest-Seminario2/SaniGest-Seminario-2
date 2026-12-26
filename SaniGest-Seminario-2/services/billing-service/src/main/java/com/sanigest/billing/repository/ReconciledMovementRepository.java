package com.sanigest.billing.repository;

import com.sanigest.billing.entity.ReconciledMovement;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface ReconciledMovementRepository extends JpaRepository<ReconciledMovement, UUID> {

    List<ReconciledMovement> findByLineIdIn(Collection<UUID> lineIds);

    boolean existsByMovementId(UUID movementId);

    boolean existsByAccountIdAndMovementIdIn(UUID accountId, Collection<UUID> movementIds);

    @Modifying
    @Query("DELETE FROM ReconciledMovement r WHERE r.lineId = :lineId")
    void deleteByLineId(UUID lineId);
}
