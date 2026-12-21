package com.sanigest.purchasing.repository;

import com.sanigest.purchasing.entity.Purchase;

import jakarta.persistence.LockModeType;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Todas las consultas reciben {@code companyId}: autorizar no sustituye el filtro por empresa. Las búsquedas con
 * {@link JpaSpecificationExecutor} parten de {@link PurchaseSpecifications}, que siempre lo incluye.
 */
public interface PurchaseRepository extends JpaRepository<Purchase, UUID>, JpaSpecificationExecutor<Purchase>,
        PurchaseTotalsRepository {

    Optional<Purchase> findByCompanyIdAndId(long companyId, UUID id);

    Optional<Purchase> findByCompanyIdAndIdempotencyKey(long companyId, UUID idempotencyKey);

    /** {@code FOR UPDATE}: dos ediciones simultáneas se serializan y la segunda ve la versión nueva (409). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM Purchase p WHERE p.companyId = :companyId AND p.id = :id")
    Optional<Purchase> findByCompanyIdAndIdForUpdate(@Param("companyId") long companyId, @Param("id") UUID id);
}
